import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { fetchUsers } from '../../api/claims';
import { fetchClient, fetchClientSnapshots, takeClient, updateAssignment, updateStage } from '../../api/clients';
import { fetchClientEmailDrafts } from '../../api/emails';
import { errorMessage } from '../../api/errors';
import { useAuth } from '../../auth/AuthContext';
import BriefSection from '../../components/BriefSection/BriefSection';
import ClaimsSection from '../../components/ClaimsSection/ClaimsSection';
import EventForm from '../../components/EventForm/EventForm';
import HistoryFeed from '../../components/HistoryFeed/HistoryFeed';
import { ErrorBox, PageHeader, Spinner, Tabs } from '../../components/ui';
import { formatDateTime } from '../../labels';
import ContactCard from './ContactCard';
import DetailsTab from './DetailsTab';
import EmailComposeModal from './EmailComposeModal';
import KpiStrip from './KpiStrip';
import LetterDraftBlock from './LetterDraftBlock';
import NextActionCard from './NextActionCard';
import SnapshotsTab from './SnapshotsTab';
import WorkPanel from './WorkPanel';
import './ClientCardPage.css';

const TABS = [
  { key: 'history', label: 'История работы' },
  { key: 'snapshots', label: 'Срезы документов' },
  { key: 'details', label: 'Реквизиты и контакты' },
  { key: 'claims', label: 'Претензии и санкции' },
];

const WORK_ACTIONS = { take: takeClient, setStage: updateStage, assign: updateAssignment };

export default function ClientCardPage() {
  const { id } = useParams();
  const { user, isAdmin } = useAuth();

  const [client, setClient] = useState(null);
  const [snapshots, setSnapshots] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const [eventsVersion, setEventsVersion] = useState(0);
  const [users, setUsers] = useState(null);
  const [tab, setTab] = useState('history');
  const [composing, setComposing] = useState(false);
  const [drafts, setDrafts] = useState(null);
  const [draftsVersion, setDraftsVersion] = useState(0);
  const [composeOpen, setComposeOpen] = useState(false);
  const [composeInitial, setComposeInitial] = useState(null);
  const [sentDraft, setSentDraft] = useState(null);
  // payload последнего составления: для «Перегенерировать» extras в черновике не хранятся
  const [lastComposePayload, setLastComposePayload] = useState(null);

  const ownClient = client != null && client.assigneeId != null && client.assigneeId === user?.id;
  const canCompose = isAdmin || ownClient;

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    setTab('history');
    setComposing(false);
    setDrafts(null);
    setSentDraft(null);
    setComposeInitial(null);
    setLastComposePayload(null);
    Promise.all([fetchClient(id), fetchClientSnapshots(id)])
      .then(([clientData, snapshotsData]) => {
        if (cancelled) return;
        setClient(clientData);
        setSnapshots(snapshotsData);
      })
      .catch((err) => {
        if (!cancelled) setError(errorMessage(err));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [id]);

  useEffect(() => {
    if (!isAdmin || users) return undefined;
    let cancelled = false;
    fetchUsers()
      .then((list) => {
        if (!cancelled) setUsers(list);
      })
      .catch(() => {
        // список не критичен: переназначение останется недоступным до перезагрузки
      });
    return () => {
      cancelled = true;
    };
  }, [isAdmin, users]);

  // Черновики писем нужны только тем, кто может их составлять (админ или ответственный).
  useEffect(() => {
    if (!canCompose) return undefined;
    let cancelled = false;
    fetchClientEmailDrafts(id)
      .then((list) => {
        if (!cancelled) setDrafts(list);
      })
      .catch(() => {
        // список не критичен: без него просто не показывается блок ревью
        if (!cancelled) setDrafts([]);
      });
    return () => {
      cancelled = true;
    };
  }, [id, canCompose, draftsVersion]);

  // Текущий id в ref: ответ медленного запроса не должен перезаписать карточку другого
  // клиента, если за это время ушли по другой ссылке.
  const currentIdRef = useRef(id);
  currentIdRef.current = id;

  const reloadClient = useCallback(async () => {
    try {
      const data = await fetchClient(id);
      if (currentIdRef.current === id) setClient(data);
    } catch (err) {
      if (currentIdRef.current === id) setError(errorMessage(err));
    }
  }, [id]);

  const run = async (action) => {
    setBusy(true);
    setError(null);
    try {
      await action();
      await reloadClient();
    } catch (err) {
      if (currentIdRef.current === id) setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  const onEventCreated = () => {
    setEventsVersion((v) => v + 1);
    setComposing(false);
    reloadClient();
  };

  const startComposing = () => {
    setTab('history');
    setComposing(true);
  };

  const openCompose = () => {
    setComposeInitial(null);
    setComposeOpen(true);
  };

  /** «Перегенерировать»: та же тема, получатель и extras, что у черновика (если известны). */
  const regenerateDraft = (draft) => {
    const previous =
      lastComposePayload != null && lastComposePayload.templateCode === draft.templateCode
        ? lastComposePayload
        : null;
    setComposeInitial({
      templateCode: draft.templateCode,
      recipientEmail: draft.recipientEmail,
      extras: previous?.extras ?? {},
    });
    setComposeOpen(true);
  };

  const onDraftCreated = (payload) => {
    setComposeOpen(false);
    setComposeInitial(null);
    setSentDraft(null);
    setLastComposePayload(payload);
    setDraftsVersion((v) => v + 1);
  };

  const onDraftSent = (sent) => {
    setSentDraft(sent);
    setDraftsVersion((v) => v + 1);
  };

  if (loading) return <Spinner />;
  if (error && !client) return <ErrorBox message={error} />;
  if (!client) return null;

  // Самый свежий PENDING-черновик (список приходит «новые раньше»).
  const pendingDraft = drafts?.find((draft) => draft.status === 'PENDING') ?? null;

  const meta = [client.kcrCode, client.inn && `ИНН ${client.inn}`, client.kpp && `КПП ${client.kpp}`]
    .filter(Boolean)
    .join(' / ');

  return (
    <>
      <PageHeader
        back={<Link to="/clients" className="back-link">← Реестр клиентов</Link>}
        title={client.organizationName ?? client.kcrCode}
        subtitle={<span className="client-meta">{meta}</span>}
        actions={
          <>
            {isAdmin && (
              <Link to={`/clients/${client.id}/edit`} className="btn">
                Изменить данные
              </Link>
            )}
            {canCompose && (
              <button type="button" className="btn" onClick={openCompose}>
                Составить письмо
              </button>
            )}
            <button type="button" className="btn btn-primary" onClick={startComposing}>
              Записать контакт
            </button>
          </>
        }
      />

      <ErrorBox message={error} />

      <KpiStrip client={client} snapshots={snapshots} />

      {sentDraft ? (
        <div className="letter-sent-note">Письмо отправлено {formatDateTime(sentDraft.sentAt)}</div>
      ) : (
        pendingDraft && (
          <LetterDraftBlock
            draft={pendingDraft}
            onSent={onDraftSent}
            onRegenerate={() => regenerateDraft(pendingDraft)}
          />
        )
      )}

      <Tabs items={TABS} active={tab} onChange={setTab} label="Разделы карточки клиента" />

      <div className="client-layout">
        <div className="client-main">
          {tab === 'history' && (
            <section className="card history-card">
              <div className="history-head">
                <div>
                  <h2>История работы</h2>
                  <p className="muted">Сначала новые события</p>
                </div>
                {!composing && (
                  <button type="button" className="btn btn-sm" onClick={() => setComposing(true)}>
                    Новая запись
                  </button>
                )}
              </div>
              {composing && (
                <div className="compose-box">
                  <EventForm
                    clientId={client.id}
                    client={client}
                    isAdmin={isAdmin}
                    currentUserId={user?.id ?? null}
                    onCreated={onEventCreated}
                  />
                  <button type="button" className="btn btn-ghost btn-sm" onClick={() => setComposing(false)}>
                    Отмена
                  </button>
                </div>
              )}
              <HistoryFeed clientId={client.id} version={eventsVersion} />
            </section>
          )}

          {tab === 'snapshots' && <SnapshotsTab snapshots={snapshots ?? []} />}

          {tab === 'details' && <DetailsTab client={client} />}

          {tab === 'claims' && (
            <section className="card">
              <h2>Претензии и санкции</h2>
              <ClaimsSection clientId={client.id} isAdmin={isAdmin} version={eventsVersion} />
            </section>
          )}
        </div>

        <aside className="client-aside">
          <NextActionCard client={client} />
          <WorkPanel
            client={client}
            isAdmin={isAdmin}
            ownClient={ownClient}
            users={users}
            busy={busy}
            run={run}
            actions={WORK_ACTIONS}
          />
          <ContactCard client={client} />
          <BriefSection clientId={client.id} />
        </aside>
      </div>

      {composeOpen && (
        <EmailComposeModal
          client={client}
          initial={composeInitial}
          onClose={() => setComposeOpen(false)}
          onCreated={onDraftCreated}
        />
      )}
    </>
  );
}

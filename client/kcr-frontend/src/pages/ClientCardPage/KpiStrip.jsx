import { ClientTypeBadges, displayedClientTypes } from '../../components/ui';
import { stageLabel } from '../../labels';
import { formatPercent } from '../../utils/format';
import './KpiStrip.css';

/** Снимки от новых к старым: «последний» и «предыдущий» для сравнения. */
export function sortSnapshots(snapshots) {
  return [...(snapshots ?? [])].sort((a, b) => String(b.snapshotDate).localeCompare(String(a.snapshotDate)));
}

export default function KpiStrip({ client, snapshots }) {
  const [latest, previous] = sortSnapshots(snapshots);

  const delta = latest && previous ? latest.notTransferredDocuments - previous.notTransferredDocuments : null;
  const deltaTone = delta === null || delta === 0 ? '' : delta < 0 ? 'is-good' : 'is-bad';
  const deltaText = delta === null ? '—' : delta === 0 ? '0' : `${delta < 0 ? '−' : '+'}${Math.abs(delta)}`;
  const share = latest?.percentNotTransferred;

  return (
    <section className="kpi-strip" aria-label="Ключевые показатели">
      <div className="kpi">
        <span className="kpi-label">Не передано</span>
        {latest ? (
          <>
            <div className="kpi-value-row">
              <span className="kpi-value">{latest.notTransferredDocuments}</span>
              {latest.totalDocuments != null && <span className="kpi-of">из {latest.totalDocuments}</span>}
            </div>
            <div className="progress kpi-progress">
              <div
                className={`progress-fill ${share >= 5 ? 'progress-warn' : ''}`}
                style={{ width: `${Math.min(share ?? 0, 100)}%` }}
              />
            </div>
          </>
        ) : (
          <span className="kpi-empty">Срезов пока нет</span>
        )}
      </div>

      <div className="kpi">
        <span className="kpi-label">От предыдущего среза</span>
        <span className={`kpi-value ${deltaTone}`}>{deltaText}</span>
        <span className="kpi-note">
          {previous
            ? `Было ${previous.notTransferredDocuments} · сейчас ${formatPercent(share)} непереданных`
            : 'Предыдущего среза нет'}
        </span>
      </div>

      <div className="kpi">
        <span className="kpi-label">Этап работы</span>
        <span className="kpi-title">{stageLabel(client.stage)}</span>
        <span className="kpi-note">
          <ClientTypeBadges types={displayedClientTypes(client)} />
        </span>
      </div>

      <div className="kpi">
        <span className="kpi-label">Ответственный</span>
        <span className="kpi-title">{client.assigneeDisplayName ?? 'Свободен'}</span>
        <span className="kpi-note">{client.assigneeDisplayName ? 'В работе' : 'Не взят в работу'}</span>
      </div>
    </section>
  );
}

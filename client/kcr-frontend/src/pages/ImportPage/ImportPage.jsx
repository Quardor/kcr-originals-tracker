import { useState } from 'react';
import { Link } from 'react-router-dom';
import { previewClientsImport, previewSnapshotsImport } from '../../api/imports';
import { errorMessage } from '../../api/errors';
import { ErrorBox, PageHeader, Tabs } from '../../components/ui';
import ImportSessionView from '../../components/ImportSessionView/ImportSessionView';
import './ImportPage.css';

const MAX_FILE_SIZE = 10 * 1024 * 1024; // лимит бэкенда — 10MB

function FilePicker({ onFile }) {
  return (
    <input
      type="file"
      accept=".xlsx,.xls"
      onChange={(e) => onFile(e.target.files?.[0] ?? null)}
    />
  );
}

/**
 * Секция одного таба: файл (+ параметры среза) → «Предпросмотр» создаёт сессию загрузки
 * и показывает <ImportSessionView>. Подтверждение и отмену делает сама карточка сессии;
 * смена файла или параметров сбрасывает результат.
 */
function PreviewSection({ title, description, withDate = false, withPeriod = false, onPreview }) {
  const [file, setFile] = useState(null);
  const [snapshotDate, setSnapshotDate] = useState('');
  const [reportingPeriod, setReportingPeriod] = useState('');
  const [detail, setDetail] = useState(null);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  const changeFile = (nextFile) => {
    setFile(nextFile);
    setDetail(null);
    setError(nextFile && nextFile.size > MAX_FILE_SIZE ? 'Файл больше 10 МБ' : null);
  };

  const runPreview = async () => {
    setError(null);
    if (!file) {
      setError('Выберите файл');
      return;
    }
    if (file.size > MAX_FILE_SIZE) {
      setError('Файл больше 10 МБ');
      return;
    }
    if (withDate && !snapshotDate) {
      setError('Укажите дату среза');
      return;
    }
    if (withPeriod && !reportingPeriod.trim()) {
      setError('Укажите отчётный период');
      return;
    }
    setBusy(true);
    try {
      setDetail(await onPreview(file, snapshotDate, reportingPeriod.trim()));
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <section className="card">
      <h2>{title}</h2>
      <p className="hint">{description}</p>

      <div className="import-controls">
        <FilePicker onFile={changeFile} />
        {withPeriod && (
          <label className="field field-inline">
            <span>Отчётный период</span>
            <input
              type="text"
              value={reportingPeriod}
              placeholder="1 кв 2026"
              onChange={(e) => {
                setReportingPeriod(e.target.value);
                setDetail(null);
              }}
            />
          </label>
        )}
        {withDate && (
          <label className="field field-inline">
            <span>Дата среза</span>
            <input
              type="date"
              value={snapshotDate}
              onChange={(e) => {
                setSnapshotDate(e.target.value);
                setDetail(null);
              }}
            />
          </label>
        )}
        <button type="button" className="btn" disabled={!file || busy} onClick={runPreview}>
          {busy ? 'Проверка…' : 'Предпросмотр'}
        </button>
      </div>

      <ErrorBox message={error} />

      {detail && (
        <ImportSessionView
          sessionId={detail.session.id}
          initialDetail={detail}
          onChange={setDetail}
          onConflict={(message) => {
            setError(message);
            setDetail(null);
          }}
        />
      )}
    </section>
  );
}

const IMPORT_TABS = [
  { key: 'clients', label: 'База клиентов' },
  { key: 'snapshots', label: 'Срезы передачи' },
];

export default function ImportPage() {
  const [tab, setTab] = useState('clients');

  return (
    <>
      <PageHeader
        title="Импорт из Excel"
        subtitle="Импорт не удаляет клиентов, которых нет в файле; срезы добавляются новыми строками и не перезаписываются. Сначала предпросмотр — запись только после подтверждения."
        actions={
          <Link to="/import/sessions" className="btn">
            История загрузок
          </Link>
        }
      />

      <Tabs items={IMPORT_TABS} active={tab} onChange={setTab} label="Тип выгрузки" />

      {tab === 'clients' && (
        <PreviewSection
          title="База клиентов"
          description="Выгрузка клиентов: обновление существующих и создание новых по коду KCR."
          onPreview={previewClientsImport}
        />
      )}

      {tab === 'snapshots' && (
        <PreviewSection
          title="Срезы передачи документов"
          description="Укажите отчётный период и дату среза: в файле должен быть один лист, он импортируется целиком независимо от имени."
          withDate
          withPeriod
          onPreview={(file, date, period) => previewSnapshotsImport(file, date, period)}
        />
      )}
    </>
  );
}

/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Fragment, useEffect, useId, useRef, useState, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { AlertTriangle, ArrowLeft, CheckCircle2, Code2, FileSpreadsheet, Table2, type LucideIcon } from 'lucide-react';
import { Button, Card, Checkbox, Dialog, cn, toast } from '@helix/ui';
import {
  COLUMN_TYPES,
  datasetKeys,
  DatasetError,
  describeError,
  useConnectionNames,
  useDataset,
  useDatasetSource,
  type ColumnProfile,
  type ColumnType,
  type Sample,
  type SourceType,
  type LoadJob,
  type Published,
  type StagedTable,
  type Stored,
  type DatasetImpact,
  type ConnectorOutput,
} from '../../api/datasets';
import { useDataSourceSource } from '../../api/datasources';
import { connectorConnectionKeys, tableLabel, type ConnectorTable, type SharedConnectorConnection } from '../../api/connector-connections';
import { useConnectors } from '../datasources/connectors';
import { QueryError } from '../files/QueryError';
import { useSession } from '../../api/repo-context';
import { formatDateTime } from '../files/format';
import { TablePicker } from './TablePicker';
import { ModelStep } from './ModelStep';
import { AssistantPanel } from './AssistantPanel';
import { ReportList } from './LineageSheet';
import { JoinsEditor } from './JoinsEditor';
import { ProfileCell } from './ProfileCell';
import { ReportPreview } from './ReportPreview';
import { CalculatedColumns } from './CalculatedColumns';
import { RowSecurityEditor } from './RowSecurityEditor';
import {
  calcColumnsFrom,
  calcProblems,
  ruleProblems,
  ruleRowsFrom,
  securityFrom,
  calcRows,
  columnsFromCalcs,
  expressionProblems,
  synonymsFrom,
  columnsFrom,
  definitionFrom,
  DELIMITERS,
  emptyForm,
  ENCODINGS,
  factTable,
  formFrom,
  excludedFrom,
  formatOf,
  isUnclaimed,
  joinProblems,
  joinRowsFrom,
  keepKeptColumns,
  mapMissing,
  modelFormFrom,
  modelFrom,
  modelProblems,
  problems,
  reconcileColumns,
  relationshipsFrom,
  tableList,
  type ColumnRow,
  type DatasetForm,
  type CalcColumn,
  type RuleRow,
  type JoinRow,
  type MissingColumn,
  type ModelForm,
  acceptSuggestion,
  type FormProblems,
  isLive,
  isYearMonth,
} from './dataset-form';
import { t, type MessageKey } from '../../i18n';
import { useEngines } from '../../api/engines';
import { EngineMissing } from '../files/EngineMissing';
import { clearPendingDatasetFile, pendingDatasetFile } from './pending-file';

const inputClass = 'h-10 w-full rounded-control border border-border-strong bg-surface px-3 text-fg';
const SOURCE_TYPES: Array<{ type: SourceType; icon: LucideIcon }> = [
  { type: 'FILE', icon: FileSpreadsheet },
  { type: 'SQL', icon: Code2 },
  { type: 'TABLES', icon: Table2 },
];
const STEPS: MessageKey[] = ['datasets.editor.steps.source', 'datasets.editor.steps.columns', 'datasets.editor.steps.model', 'datasets.editor.steps.finish'];
const PREVIEW_ROWS = 20;
/** How often a background load is checked. */
export const LOAD_POLL_MS = 500;

/** Create a dataset, or edit one (`id`): its source, its columns, its model, then save (load a file) and publish. */
export function DatasetEditorPage({ id, onDone }: { id?: string; onDone: () => void }) {
  const existing = useDataset(id);
  if (id && existing.isPending) return <p className="m-0 py-10 text-fg-muted">{t('datasets.loading')}</p>;
  if (id && existing.isError) return <QueryError error={existing.error} onRetry={() => void existing.refetch()} secondary={{ label: t('datasets.editor.back'), onClick: onDone }} />;
  return <Editor key={id ?? 'new'} initial={existing.data} onDone={onDone} />;
}

function Editor({ initial, onDone }: { initial?: Stored; onDone: () => void }) {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const [step, setStep] = useState(0);
  // CWBA-1019: a new dataset may start from a file chosen in Files' upload dialog ("Make a dataset").
  const [handed] = useState<File | null>(() => (initial ? null : pendingDatasetFile()));
  const [form, setForm] = useState<DatasetForm>(() =>
    initial ? formFrom(initial.definition) : handed ? { ...emptyForm(), name: handed.name.replace(/\.[^.]+$/, ''), format: formatOf(handed.name) } : emptyForm(),
  );
  const [file, setFile] = useState<File | null>(handed);
  useEffect(() => {
    if (handed) clearPendingDatasetFile(handed);
  }, [handed]);
  const [stored, setStored] = useState<Stored | undefined>(initial);
  const [sample, setSample] = useState<Sample | null>(null);
  const [grids, setGrids] = useState<Array<{ table?: string; sample: Sample }>>([]);
  const [rows, setRows] = useState<ColumnRow[]>([]);
  // Stored columns the changed source no longer has, and what the author chose for each (a new column's source name, or null to remove).
  const [missing, setMissing] = useState<MissingColumn[]>([]);
  const [choices, setChoices] = useState<Record<string, string | null>>({});
  const [checked, setChecked] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [joins, setJoins] = useState<JoinRow[]>([]);
  const [joinsChecked, setJoinsChecked] = useState(false);
  const [model, setModel] = useState<ModelForm | null>(null);
  // Calculated columns (CWBA-74), apart from the source's columns; and what the server last said about expressions.
  const [calcs, setCalcs] = useState<CalcColumn[]>(() => calcColumnsFrom(initial?.definition.columns));
  const [calcsChecked, setCalcsChecked] = useState(false);
  const [previewError, setPreviewError] = useState<unknown>(null);
  // Who sees which rows (CWBA-75).
  const [rules, setRules] = useState<RuleRow[]>(() => ruleRowsFrom(initial?.definition.security?.rules));
  const [rulesChecked, setRulesChecked] = useState(false);
  // Why this publish was made, kept with its version (CWBA-76).
  const [versionNote, setVersionNote] = useState('');
  const [modelChecked, setModelChecked] = useState(false);
  const [result, setResult] = useState<{ staged?: StagedTable; published?: Published } | null>(null);
  // Where the loaded rows are written (CWBA-628); null: nowhere.
  const [output, setOutput] = useState<ConnectorOutput | null>(() => initial?.definition.connectorOutput ?? null);
  const connectorApi = useDataSourceSource().connectorConnections;
  // Connector connections you may read from: offered as a source only when there is one (CWBA-627).
  const readable = useQuery({
    queryKey: connectorConnectionKeys.shared('READ'),
    queryFn: ({ signal }) => connectorApi!.shared('READ', signal),
    enabled: !!connectorApi,
    retry: false,
  });
  // CWBA-1034: without the Pipelines engine a new dataset can't come from a transformation; an existing one keeps its origin
  const pipelines = useEngines().state('pipelines');
  const offered = pipelines.runtime || form.origin === 'KTR' ? ORIGINS : ORIGINS.filter((o) => o !== 'KTR');
  const origins: Array<DatasetForm['origin']> = connectorApi && ((readable.data?.length ?? 0) > 0 || form.origin === 'CONNECTOR') ? [...offered, 'CONNECTOR'] : offered;
  const [load, setLoad] = useState<LoadJob | null>(null);
  const formId = useId();
  const connections = useConnectionNames(form.sourceType !== 'FILE');
  const found = problems(form, file !== null);
  const update = (patch: Partial<DatasetForm>) => setForm((f) => ({ ...f, ...patch }));
  const refreshList = () => queryClient.invalidateQueries({ queryKey: datasetKeys.all });
  const me = useSession().data?.userName;

  /**
   * Before the first preview saves a new dataset (CWBA-778): a dataset with this name already there. The user's own
   * draft that was never published is reused, so an attempt given up and started again doesn't leave a second draft;
   * any other is a name taken. Can't tell (the list fails): a new draft, as before.
   */
  const draftToReuse = async (name: string): Promise<Stored | undefined> => {
    const wanted = name.trim().toLocaleLowerCase();
    const list = await queryClient.fetchQuery({ queryKey: datasetKeys.all, queryFn: ({ signal }) => api.list(signal), staleTime: 0 }).catch(() => null);
    const same = list?.datasets.filter((d) => d.name.trim().toLocaleLowerCase() === wanted) ?? [];
    if (!same.length) return undefined;
    const mine = same.find((d) => !d.published && !!me && d.owner === me);
    if (!mine) throw new Error(t('datasets.editor.nameTaken', { name: name.trim() }));
    const got = await api.get(mine.id);
    toast(t('datasets.editor.reusedDraft', { name: got.definition.name ?? name.trim() }));
    return got;
  };

  const preview = useMutation({
    // `use`: the form to preview, when it was just changed (state updates after this runs).
    mutationFn: async (use?: DatasetForm) => {
      const f = use ?? form;
      const definition = definitionFrom(f, stored?.definition);
      const base = stored ?? (await draftToReuse(f.name));
      let next = base ? await api.update(base.definition.id!, definitionFrom(f, base.definition), base.version) : await api.create(definition);
      setStored(next);
      if (f.sourceType === 'FILE' && f.origin !== 'UPLOAD' && !isLive(f)) {
        // Fetched now (CWBA-77): the newest file in the folder, or what the API answers, becomes the dataset's file.
        await api.pull(next.definition.id!, next.version);
        next = await api.get(next.definition.id!);
        setStored(next);
        const pulled = next.definition.source?.file;
        update({ filePath: pulled?.path ?? '', fileName: pulled?.originalName ?? '', format: pulled?.format ?? 'CSV' });
      } else if (f.sourceType === 'FILE' && file) {
        // The server stores the file and records it in the definition, which gets a new version.
        next = await api.uploadFile(next.definition.id!, next.version, file);
        setStored(next);
        const uploaded = next.definition.source?.file;
        update({ filePath: uploaded?.path ?? '', fileName: uploaded?.originalName ?? file.name, format: uploaded?.format ?? 'CSV' });
        setFile(null);
      }
      void refreshList();
      // The server samples one table at a time: with several, each, then their columns together.
      const tables = f.sourceType === 'TABLES' ? tableList(f.tables) : [];
      const id = next.definition.id!;
      const grids =
        tables.length > 1
          ? await Promise.all(tables.map(async (table) => ({ table, sample: await api.sample(id, undefined, table) })))
          : [{ table: undefined, sample: await api.sample(id) }];
      const sample: Sample = {
        columns: grids.flatMap((g) => g.sample.columns.map((c) => (g.table ? { ...c, table: c.table ?? g.table } : c))),
        rows: grids.length === 1 ? grids[0]!.sample.rows : [],
        truncated: grids.some((g) => g.sample.truncated),
      };
      return { next, sample, grids };
    },
    onMutate: () => setError(null),
    onSuccess: ({ next, sample, grids }) => {
      setSample(sample);
      setGrids(grids);
      const sourceColumns = next.definition.columns?.filter((c) => !c.expression);
      const reconciled = reconcileColumns(sample, sourceColumns, next.definition.model, form.sourceType !== 'FILE', next.definition.excludedColumns);
      setRows(reconciled.rows);
      setMissing(reconciled.missing);
      setChoices({});
      const tables = form.sourceType === 'TABLES' ? tableList(form.tables) : [];
      setJoins(tables.length > 1 ? joinRowsFrom(next.definition.relationships, tables, sample) : []);
      setStep(1);
    },
    onError: setError,
  });

  /** The definition saving stores. */
  const toSave = () => {
    const { security: _stored, ...base } = definitionFrom(form, stored!.definition, [...columnsFrom(rows), ...columnsFromCalcs(calcs)], model ? modelFrom(model) : undefined, relationshipsFrom(joins));
    const security = securityFrom(rules);
    const { connectorOutput: _was, ...rest } = base;
    const writes = output && form.sourceType === 'FILE' && !isLive(form) ? { connectorOutput: output } : {};
    return { ...rest, ...writes, ...(security ? { security } : {}), excludedColumns: excludedFrom(rows) };
  };

  const save = useMutation({
    mutationFn: async ({ publish }: { publish: boolean }): Promise<{ staged?: StagedTable; published?: Published } | 'cancelled'> => {
      const id = stored!.definition.id!;
      const definition = toSave();
      let next = await api.update(id, definition, stored!.version);
      setStored(next);
      let staged: StagedTable | undefined;
      if (form.sourceType === 'FILE' && !isLive(form)) {
        // Large files take a while: load in the background and follow it.
        let job = await api.startLoad(id, next.version);
        setLoad(job);
        while (job.state === 'RUNNING') {
          await new Promise((r) => setTimeout(r, LOAD_POLL_MS));
          job = await api.loadStatus(id);
          setLoad(job);
        }
        setLoad(null);
        if (job.state === 'FAILED') {
          throw new DatasetError(422, job.error?.code ?? 'internal', job.error?.message ?? '', job.error?.path);
        }
        if (job.state === 'CANCELLED') return 'cancelled';
        next = await api.get(id);
        setStored(next);
        staged = job.table;
      }
      if (!publish) return { staged };
      const { published, version } = await api.publish(id, next.version, versionNote);
      setStored({ ...next, version });
      return { staged, published };
    },
    onMutate: () => setError(null),
    onSuccess: (outcome) => {
      void refreshList();
      void queryClient.invalidateQueries({ queryKey: datasetKeys.one(stored!.definition.id!) });
      if (outcome === 'cancelled') {
        toast(t('datasets.editor.loadCancelled'));
        return;
      }
      toast(t('datasets.editor.saved', { name: form.name.trim() }));
      if (outcome.staged || outcome.published) setResult(outcome);
      else onDone();
    },
    onError: (e) => {
      setLoad(null);
      setError(e);
    },
  });

  // Before publishing over a published dataset: the reports the change would break (CWBA-80), to confirm first. Published
  // as the server tells: its names are fixed, and a wizard upgrade has been published over its source.
  const legacy = stored?.definition.legacy;
  const wasPublished = !!(legacy?.domainId && legacy.modelId && legacy.catalogName && (!legacy.upgradedFrom || legacy.publishedAt));
  const [impact, setImpact] = useState<DatasetImpact | null>(null);
  const checkImpact = useMutation({
    mutationFn: () => api.impact(stored!.definition.id!, toSave()),
    onSuccess: (found) => (found.affected.length > 0 || found.hidden > 0 ? setImpact(found) : save.mutate({ publish: true })),
    // CWBA-1003: can't tell which reports break: ask, rather than publish as if none did
    onError: (e) => setUnchecked(e instanceof Error && e.message ? e.message : t('datasets.lineage.uncheckedTitle')),
  });
  const [unchecked, setUnchecked] = useState<string | null>(null);

  const startPreview = () => {
    setChecked(true);
    if (Object.keys(found).length === 0) preview.mutate(undefined);
  };
  // Each column's profile, once the source has been read: worked out on the server over many more rows than the sample.
  const profileTables = form.sourceType === 'TABLES' && tableList(form.tables).length > 1 ? tableList(form.tables) : [];
  const profile = useQuery({
    queryKey: datasetKeys.profile(stored?.definition.id ?? '', stored?.version ?? '', profileTables),
    queryFn: async () => {
      const id = stored!.definition.id!;
      const parts = profileTables.length
        ? await Promise.all(profileTables.map(async (table) => ({ table, profile: await api.profile(id, table) })))
        : [{ table: undefined, profile: await api.profile(id) }];
      const byColumn = new Map<string, ColumnProfile>();
      for (const { table, profile: p } of parts) {
        for (const c of p.columns) byColumn.set(`${c.table ?? table ?? ''}\u0000${c.name}`, c);
      }
      return byColumn;
    },
    enabled: step === 1 && sample !== null && stored !== undefined,
    staleTime: Infinity,
    retry: false,
  });
  const profileState = profile.isError ? 'error' : profile.isPending ? 'loading' : 'ready';
  const kept = rows.filter((r) => r.keep).length;
  const undecided = missing.filter((m) => !(m.column.name in choices)).length;
  const choose = (m: MissingColumn, target: string | null) => {
    setRows((current) => mapMissing(current, m, target, form.sourceType !== 'FILE'));
    setChoices((c) => ({ ...c, [m.column.name]: target }));
  };
  const acceptSuggestions = () => {
    const used = new Set(Object.values(choices).filter(Boolean));
    for (const m of missing) {
      if (m.column.name in choices || !m.suggestion || used.has(m.suggestion)) continue;
      used.add(m.suggestion);
      choose(m, m.suggestion);
    }
  };
  const multiTable = joins.length > 0;
  const fact = multiTable ? factTable(joins, tableList(form.tables)) : undefined;
  const foundInJoins = multiTable ? joinProblems(joins, tableList(form.tables)) : {};
  // The source's columns, then the calculated ones, as the model sees them.
  const allRows = [...rows, ...calcRows(calcs, rows)];
  const foundInModel = model ? modelProblems(model, allRows, fact, joins) : {};
  const foundInCalcs = calcProblems(calcs, rows);
  const fromServer = previewError instanceof DatasetError ? expressionProblems(previewError.problems, columnsFrom(rows).length) : {};
  const toModel = () => {
    setJoinsChecked(true);
    setCalcsChecked(true);
    if (Object.keys(foundInJoins).length > 0 || Object.keys(foundInCalcs).length > 0) return;
    setModel((m) => (m ? keepKeptColumns(m, allRows) : modelFormFrom(stored?.definition.model, allRows, fact)));
    setStep(2);
  };
  const foundInRules = ruleProblems(rules, allRows);
  const toFinish = () => {
    setModelChecked(true);
    setRulesChecked(true);
    if (Object.keys(foundInModel).length === 0 && Object.keys(foundInRules).length === 0) setStep(3);
  };
  const title = initial ? t('datasets.editor.editTitle', { name: initial.definition.name }) : t('datasets.editor.newTitle');
  // The draft as it stands, for the preview of what reports will see (CWBA-67): without a model on the columns step.
  const draft = (withModel: boolean) => {
    const { model: _stored, security: _rules, ...d } = definitionFrom(form, stored?.definition, [...columnsFrom(rows), ...columnsFromCalcs(calcs)], undefined, relationshipsFrom(joins));
    const security = securityFrom(rules);
    return { ...d, ...(withModel && model ? { model: modelFrom(model) } : {}), ...(security ? { security } : {}), excludedColumns: excludedFrom(rows) };
  };
  const draftFileUnloaded = form.sourceType === 'FILE' && !isLive(form) && !(stored?.definition.source?.connection && stored.definition.source.file?.path === form.filePath);
  // Before the first save, the server loads the file's first rows for this session's previews (CWBA-828), once the
  // stored draft has the file the form shows; dropped when the editor closes (and by the server on load, idle or sign-out).
  const draftId = stored?.definition.id;
  const draftFile = stored?.definition.source?.file?.path ?? '';
  const draftTable = useQuery({
    queryKey: datasetKeys.draftTable(draftId ?? '', draftFile),
    queryFn: ({ signal }) => api.prepareDraftTable(draftId!, signal),
    enabled: draftFileUnloaded && !!draftId && !!draftFile && draftFile === form.filePath && step > 0,
    retry: false,
    staleTime: 5 * 60_000,
  });
  const madeDraftTable = useRef<string | undefined>(undefined);
  if (draftTable.data?.ready && !draftTable.data.loaded && draftId) madeDraftTable.current = draftId;
  useEffect(
    () => () => {
      if (madeDraftTable.current) void api.dropDraftTable(madeDraftTable.current).catch(() => {});
    },
    [api],
  );
  const firstRows = draftFileUnloaded && !!draftTable.data?.ready && !draftTable.data.loaded;
  const firstRowsNote = firstRows ? t('datasets.editor.reportPreview.firstRows', { count: draftTable.data!.cap }) : undefined;
  const modelBlocked =
    kept === 0
      ? t('datasets.editor.noColumns')
      : undecided > 0
        ? t('datasets.editor.reportPreview.chooseMissing')
        : Object.keys(foundInJoins).length > 0
          ? t('datasets.editor.reportPreview.fixJoins')
          : undefined;
  // Reports read the loaded table, so their preview waits for the file to be loaded; the assistant doesn't (CWBA-812):
  // the server profiles the uploaded file itself.
  // Without them (a token call, another server node, a file that can't be read) the preview says to save first.
  const previewBlocked = !draftFileUnloaded || firstRows
    ? modelBlocked
    : draftTable.isFetching
      ? t('datasets.editor.reportPreview.readingFile')
      : (draftTable.data?.reason ?? t('datasets.editor.reportPreview.loadFirst'));

  return (
    <div className="flex flex-col gap-5 pt-1">
      <header className="flex flex-col gap-2">
        <button type="button" onClick={onDone} className="inline-flex w-fit items-center gap-1.5 text-[13px] font-semibold text-fg-soft hover:text-fg">
          <ArrowLeft size={15} aria-hidden="true" />
          {t('datasets.editor.back')}
        </button>
        <h1 className="m-0 text-[28px] font-extrabold tracking-[-0.02em]">{title}</h1>
        <ol aria-label={t('datasets.editor.stepOf', { step: step + 1, count: STEPS.length })} className="m-0 flex list-none flex-wrap gap-2 p-0">
          {STEPS.map((label, i) => (
            <li
              key={label}
              aria-current={i === step ? 'step' : undefined}
              className={cn(
                'flex items-center gap-2 rounded-full px-3 py-1 text-[12.5px] font-semibold',
                i === step ? 'bg-accent text-accent-ink' : i < step ? 'bg-accent-soft text-accent' : 'bg-divider text-fg-muted',
              )}
            >
              <span aria-hidden="true">{i + 1}</span>
              {t(label)}
            </li>
          ))}
        </ol>
      </header>

      {error !== null && <ErrorPanel error={error} />}

      {step === 0 && (
        <Card className="flex flex-col gap-5 p-[18px]">
          <Field label={t('datasets.editor.name')} problem={checked ? found.name : undefined}>
            {(props) => <input {...props} value={form.name} onChange={(e) => update({ name: e.target.value })} className={inputClass} />}
          </Field>
          <Field label={t('datasets.editor.description')} hint={t('datasets.editor.descriptionHint')}>
            {(props) => (
              <textarea {...props} rows={2} value={form.description} onChange={(e) => update({ description: e.target.value })} className={cn(inputClass, 'h-auto py-2')} />
            )}
          </Field>

          <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
            <legend className="mb-2 p-0 font-semibold">{t('datasets.editor.sourceType')}</legend>
            <div className="grid gap-2 sm:grid-cols-3">
              {SOURCE_TYPES.map(({ type, icon: Icon }) => (
                <label
                  key={type}
                  className={cn(
                    'flex cursor-pointer flex-col gap-1.5 rounded-card border p-3.5',
                    form.sourceType === type ? 'border-accent bg-accent-soft' : 'border-border hover:border-border-strong',
                  )}
                >
                  <span className="flex items-center gap-2 font-semibold">
                    <input
                      type="radio"
                      name={`${formId}-source`}
                      value={type}
                      checked={form.sourceType === type}
                      onChange={() => update({ sourceType: type })}
                      aria-labelledby={`${formId}-${type}`}
                      aria-describedby={`${formId}-${type}-hint`}
                      className="accent-[var(--hx-accent)]"
                    />
                    <Icon size={16} aria-hidden="true" className="text-accent" />
                    <span id={`${formId}-${type}`}>{t(`datasets.source.${type}`)}</span>
                  </span>
                  <span id={`${formId}-${type}-hint`} className="text-[12.5px] text-fg-muted">
                    {t(`datasets.editor.sourceHint.${type}`)}
                  </span>
                </label>
              ))}
            </div>
          </fieldset>

          {form.sourceType === 'FILE' ? (
            <>
              <OriginPicker
                value={form.origin}
                origins={origins}
                onChange={(origin) => update(origin === 'API' ? { origin, format: 'JSON' } : origin === 'KTR' || origin === 'CONNECTOR' ? { origin, format: 'CSV' } : { origin })}
              />
              {form.origin === 'UPLOAD' ? (
                <FileFields
                  form={form}
                  file={file}
                  onFile={(f) => {
                    setFile(f);
                    // The format follows the file; a different workbook starts again from its first sheet.
                    if (f) update({ format: formatOf(f.name), sheet: '', startRow: 1 });
                  }}
                  update={update}
                  problem={checked ? found.file : undefined}
                />
              ) : form.origin === 'CONNECTOR' ? (
                <ConnectorSourceFields form={form} update={update} problems={checked ? found : {}} connections={readable.data ?? []} />
              ) : (
                <RemoteFields form={form} update={update} problems={checked ? found : {}} />
              )}
              {form.format === 'JSON' && (
                <Field label={t('datasets.editor.remote.jsonPath')} hint={t('datasets.editor.remote.jsonPathHint')}>
                  {(props) => (
                    <input {...props} value={form.jsonPath} placeholder="data.items[*]" onChange={(e) => update({ jsonPath: e.target.value })} className={cn(inputClass, 'font-mono text-[13px]')} />
                  )}
                </Field>
              )}
            </>
          ) : (
            <>
              <Field label={t('datasets.editor.connection')} problem={checked ? found.connection : undefined} hint={connections.data?.length === 0 ? t('datasets.editor.noConnections') : undefined}>
                {(props) => (
                  <select {...props} value={form.connection} onChange={(e) => update({ connection: e.target.value })} className={inputClass}>
                    <option value="">{t('datasets.editor.chooseConnection')}</option>
                    {(connections.data ?? []).map((name) => (
                      <option key={name} value={name}>
                        {name}
                      </option>
                    ))}
                  </select>
                )}
              </Field>
              {form.sourceType === 'SQL' ? (
                <Field label={t('datasets.editor.sql')} hint={t('datasets.editor.sqlHint')} problem={checked ? found.sql : undefined}>
                  {(props) => (
                    <textarea
                      {...props}
                      rows={6}
                      spellCheck={false}
                      value={form.sql}
                      onChange={(e) => update({ sql: e.target.value })}
                      className={cn(inputClass, 'h-auto py-2 font-mono text-[13px]')}
                    />
                  )}
                </Field>
              ) : (
                <TablePicker
                  connection={form.connection}
                  value={form.tables}
                  onChange={(tables) => update({ tables })}
                  aliases={form.aliases}
                  onAliasesChange={(aliases, tables) => update({ aliases, tables })}
                  problem={checked ? found.tables : undefined}
                />
              )}
            </>
          )}

          <div className="flex flex-wrap items-center gap-3 border-t border-divider pt-4">
            <Button variant="primary" size="sm" onClick={startPreview} disabled={preview.isPending}>
              {preview.isPending ? t('datasets.editor.previewing') : t('datasets.editor.preview')}
            </Button>
            {!stored && <span className="text-[12.5px] text-fg-muted">{t('datasets.editor.draftNote')}</span>}
          </div>
        </Card>
      )}

      {step === 1 && sample && (
        <Card className="flex flex-col gap-4 p-[18px]">
          {grids.length === 1 && grids[0]!.sample.sheets && (
            <WorkbookBar
              sheets={grids[0]!.sample.sheets}
              sheet={form.sheet}
              startRow={form.startRow}
              busy={preview.isPending}
              onApply={(sheet, startRow) => {
                const next = { ...form, sheet, startRow };
                setForm(next);
                preview.mutate(next);
              }}
            />
          )}
          {missing.length > 0 && <SourceChanges missing={missing} rows={rows} choices={choices} onChoose={choose} onAccept={acceptSuggestions} />}
          <p className="m-0 text-fg-soft">{t('datasets.editor.columnsIntro')}</p>
          <ColumnsTable rows={rows} onChange={setRows} profiles={profile.data} profileState={profileState} />
          {multiTable && (
            <JoinsEditor datasetId={stored?.definition.id} tables={tableList(form.tables)} sample={sample} joins={joins} onChange={setJoins} problems={foundInJoins} checked={joinsChecked} />
          )}
          <CalculatedColumns calcs={calcs} columns={rows} onChange={setCalcs} problems={foundInCalcs} serverProblems={fromServer} checked={calcsChecked} />
          {stored && (
            <ReportPreview
              datasetId={stored.definition.id!}
              definition={draft(false)}
              rows={allRows}
              note={firstRowsNote}
              blocked={previewBlocked ?? (Object.keys(foundInCalcs).length > 0 ? t('datasets.editor.reportPreview.fixCalcs') : undefined)}
              onError={setPreviewError}
            />
          )}
          <section aria-label={t('datasets.editor.sampleTitle')} className="flex flex-col gap-3">
            {grids.map((g) => (
              <SampleGrid key={g.table ?? ''} sample={g.sample} table={g.table} />
            ))}
          </section>
          <div className="flex flex-wrap items-center gap-3 border-t border-divider pt-4">
            <Button size="sm" onClick={() => setStep(0)}>
              {t('datasets.editor.previous')}
            </Button>
            <Button variant="primary" size="sm" disabled={kept === 0 || undecided > 0} onClick={toModel}>
              {t('datasets.editor.next')}
            </Button>
            {kept === 0 && <span className="text-[12.5px] text-danger-fg">{t('datasets.editor.noColumns')}</span>}
            {kept > 0 && undecided > 0 && <span className="text-[12.5px] text-danger-fg">{t('datasets.editor.changes.undecided')}</span>}
          </div>
        </Card>
      )}

      {step === 2 && model && (
        <Card className="flex flex-col gap-4 p-[18px]">
          {stored && (
            <AssistantPanel
              datasetId={stored.definition.id!}
              definition={() => draft(true)}
              blocked={modelBlocked}
              fileNotLoaded={draftFileUnloaded && !firstRows}
              firstRows={firstRows}
              onAccept={(suggestion) => {
                // Each piece from its latest state, so accepting several at once builds on each one.
                const context = { rows, model, joins };
                setRows((r) => acceptSuggestion(suggestion, { ...context, rows: r }).rows);
                setModel((m) => (m ? acceptSuggestion(suggestion, { ...context, model: m }).model : m));
                setJoins((j) => acceptSuggestion(suggestion, { ...context, joins: j }).joins);
              }}
            />
          )}
          <ModelStep model={model} rows={allRows} fact={fact} onChange={setModel} problems={foundInModel} serverProblems={fromServer} checked={modelChecked} />
          <RowSecurityEditor rules={rules} rows={allRows} onChange={setRules} problems={foundInRules} checked={rulesChecked} />
          {stored && (
            <ReportPreview
              datasetId={stored.definition.id!}
              definition={draft(true)}
              rows={allRows}
              model={model}
              note={firstRowsNote}
              asRole={rules.length > 0}
              onError={setPreviewError}
              blocked={
                previewBlocked ??
                (Object.keys(foundInModel).length > 0 || Object.keys(foundInRules).length > 0 ? t('datasets.editor.reportPreview.fixModel') : undefined)
              }
            />
          )}
          <div className="flex flex-wrap items-center gap-3 border-t border-divider pt-4">
            <Button size="sm" onClick={() => setStep(1)}>
              {t('datasets.editor.previous')}
            </Button>
            <Button variant="primary" size="sm" onClick={toFinish}>
              {t('datasets.editor.next')}
            </Button>
            {modelChecked && Object.keys(foundInModel).length > 0 && <span className="text-[12.5px] text-danger-fg">{t('datasets.editor.model.fix')}</span>}
          </div>
        </Card>
      )}

      {step === 3 && !result && (
        <Card className="flex flex-col gap-3 p-[18px]">
          <h2 className="m-0 text-[17px] font-bold">{t('datasets.editor.summary')}</h2>
          <dl className="m-0 grid grid-cols-[max-content_1fr] gap-x-6 gap-y-1.5">
            <dt className="text-fg-muted">{t('datasets.editor.name')}</dt>
            <dd className="m-0 font-semibold">{form.name.trim()}</dd>
            <dt className="text-fg-muted">{t('datasets.editor.steps.source')}</dt>
            <dd className="m-0">
              {t(`datasets.source.${form.sourceType}`)}
              {form.sourceType !== 'FILE' && form.connection ? ` · ${form.connection}` : ''}
            </dd>
            <dt className="text-fg-muted">{t('datasets.editor.steps.columns')}</dt>
            <dd className="m-0">{t('datasets.editor.summaryColumns', { count: kept, total: rows.length })}</dd>
            <dt className="text-fg-muted">{t('datasets.editor.steps.model')}</dt>
            <dd className="m-0">{t('datasets.editor.summaryModel', { dimensions: model?.dimensions.length ?? 0, measures: model?.measures.length ?? 0 })}</dd>
          </dl>
          {form.sourceType === 'FILE' && <p className="m-0 text-[13px] text-fg-muted">{isLive(form) ? t('datasets.editor.summaryLive') : t('datasets.editor.summaryFile')}</p>}
          <p className="m-0 text-[13px] text-fg-muted">{t('datasets.editor.publishNote')}</p>
          {connectorApi && form.sourceType === 'FILE' && !isLive(form) && <ConnectorOutputFields value={output} onChange={setOutput} />}
          <label className="flex flex-col gap-1 text-[13px] font-semibold">
            {t('datasets.editor.versionNote')}
            <input value={versionNote} onChange={(e) => setVersionNote(e.target.value)} className={cn(inputClass, 'font-normal')} />
          </label>
          {stored?.definition.legacy?.upgradedFrom && !stored.definition.legacy.publishedAt && (
            // CWBA-64: the first publish replaces the wizard source reports run on today.
            <p role="note" className="m-0 rounded-control bg-accent-soft px-3 py-2 text-[13px] text-fg">
              {t('datasets.editor.publishReplacesWizard', { domainId: stored.definition.legacy.domainId ?? '' })}
            </p>
          )}
          {load && (
            <div role="status" className="flex flex-wrap items-center gap-3 rounded-card bg-accent-soft px-4 py-3">
              <span className="flex-1 text-[13.5px]">{t('datasets.editor.loadProgress', { read: load.rowsRead, loaded: load.rowsLoaded })}</span>
              <Button size="sm" onClick={() => void api.cancelLoad(stored!.definition.id!).catch(() => undefined)}>
                {t('datasets.editor.stopLoading')}
              </Button>
            </div>
          )}
          <div className="flex flex-wrap items-center gap-3 border-t border-divider pt-4">
            <Button size="sm" onClick={() => setStep(2)} disabled={save.isPending}>
              {t('datasets.editor.previous')}
            </Button>
            <Button variant="primary" size="sm" onClick={() => (wasPublished ? checkImpact.mutate() : save.mutate({ publish: true }))} disabled={save.isPending || checkImpact.isPending || outputIncomplete(output)}>
              {save.isPending ? (load ? t('datasets.editor.loadingFile') : t('datasets.editor.publishing')) : t('datasets.editor.publish')}
            </Button>
            {/* CWBA-785 D7: one primary Publish, a secondary Save as draft, and what the difference is */}
            <Button size="sm" onClick={() => save.mutate({ publish: false })} disabled={save.isPending || outputIncomplete(output)}>
              {t('datasets.editor.saveOnly')}
            </Button>
            <p className="m-0 basis-full text-[12.5px] text-fg-muted">
              {form.sourceType === 'FILE' && !isLive(form) ? t('datasets.editor.draftHintFile') : t('datasets.editor.draftHint')}
            </p>
          </div>
        </Card>
      )}

      {result && (
        <Card className="flex flex-col gap-3 p-[18px]" role="status">
          {result.staged && (
            <>
              <p className="m-0 flex items-center gap-2 font-semibold">
                <CheckCircle2 size={18} aria-hidden="true" className="text-success-fg" />
                {t('datasets.editor.loaded', { count: result.staged.rows })}
              </p>
              <Notes title={t('datasets.editor.warnings')} notes={result.staged.warnings} />
            </>
          )}
          {result.published && (
            <>
              <p className="m-0 flex items-center gap-2 font-semibold">
                <CheckCircle2 size={18} aria-hidden="true" className="text-success-fg" />
                {t('datasets.editor.published', { name: result.published.catalogName })}
              </p>
              <p className="m-0 text-[13px] text-fg-soft">
                {result.published.analysis ? t('datasets.editor.publishedAnalysis') : t('datasets.editor.publishedReports')}
              </p>
              <Notes title={t('datasets.editor.publishedNotes')} notes={result.published.warnings} />
            </>
          )}
          <div className="border-t border-divider pt-4">
            <Button variant="primary" size="sm" onClick={onDone}>
              {t('datasets.editor.done')}
            </Button>
          </div>
        </Card>
      )}
      <Dialog
        open={unchecked !== null}
        onClose={() => setUnchecked(null)}
        title={t('datasets.lineage.uncheckedTitle')}
        description={t('datasets.lineage.uncheckedDescription')}
        actions={
          <>
            <Button size="sm" onClick={() => setUnchecked(null)}>
              {t('common.cancel')}
            </Button>
            <Button
              size="sm"
              variant="danger"
              onClick={() => {
                setUnchecked(null);
                save.mutate({ publish: true });
              }}
            >
              {t('datasets.lineage.publishAnyway')}
            </Button>
          </>
        }
      >
        {unchecked && <p className="m-0 text-[13px] text-fg-soft">{unchecked}</p>}
      </Dialog>
      <Dialog
        open={impact !== null}
        onClose={() => setImpact(null)}
        title={t('datasets.lineage.breaksTitle', { count: (impact?.affected.length ?? 0) + (impact?.hidden ?? 0) })}
        description={t('datasets.lineage.breaksDescription')}
        actions={
          <>
            <Button size="sm" onClick={() => setImpact(null)}>
              {t('common.cancel')}
            </Button>
            <Button
              size="sm"
              variant="danger"
              onClick={() => {
                setImpact(null);
                save.mutate({ publish: true });
              }}
            >
              {t('datasets.lineage.publishAnyway')}
            </Button>
          </>
        }
      >
        {impact && (
          <div className="flex flex-col gap-2">
            <ReportList label={t('datasets.lineage.breaks')} reports={impact.affected} missing={(path) => impact.affected.find((a) => a.path === path)?.missing} />
            {impact.hidden > 0 && <p className="m-0 text-[13px] text-fg-soft">{t('datasets.lineage.hidden', { count: impact.hidden })}</p>}
          </div>
        )}
      </Dialog>
    </div>
  );
}

function Notes({ title, notes }: { title: string; notes: string[] }) {
  if (notes.length === 0) return null;
  return (
    <div className="flex flex-col gap-1.5">
      <p className="m-0 flex items-center gap-2 text-[13px] font-semibold">
        <AlertTriangle size={15} aria-hidden="true" className="text-warning-fg" />
        {title}
      </p>
      <ul className="m-0 flex list-disc flex-col gap-1 pl-5 text-[13px] text-fg-soft">
        {notes.map((w) => (
          <li key={w}>{w}</li>
        ))}
      </ul>
    </div>
  );
}

const ORIGINS: Array<DatasetForm['origin']> = ['UPLOAD', 'CLOUD', 'API', 'KTR'];

/** Where a file dataset's file comes from (CWBA-77). */
function OriginPicker({ value, origins, onChange }: { value: DatasetForm['origin']; origins: Array<DatasetForm['origin']>; onChange: (origin: DatasetForm['origin']) => void }) {
  const id = useId();
  return (
    <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
      <legend className="mb-1 font-semibold">{t('datasets.editor.remote.origin')}</legend>
      <div className="flex flex-wrap gap-x-5 gap-y-2">
        {origins.map((o) => (
          <label key={o} className="flex items-center gap-2">
            <input type="radio" name={`${id}-origin`} checked={value === o} onChange={() => onChange(o)} className="accent-[var(--hx-accent)]" />
            {t(`datasets.editor.remote.origins.${o}`)}
          </label>
        ))}
      </div>
    </fieldset>
  );
}

const tableKey = (t: ConnectorTable) => JSON.stringify([t.namespace, t.name]);

/** A connector connection shared with you for Read, and the table each load reads through it (CWBA-627). */
function ConnectorSourceFields({
  form,
  update,
  problems,
  connections,
}: {
  form: DatasetForm;
  update: (patch: Partial<DatasetForm>) => void;
  problems: FormProblems;
  connections: SharedConnectorConnection[];
}) {
  const api = useDataSourceSource().connectorConnections!;
  const tables = useQuery({
    queryKey: connectorConnectionKeys.tables(form.nativeConnection),
    queryFn: ({ signal }) => api.tables(form.nativeConnection, signal),
    enabled: !!form.nativeConnection,
    retry: false,
  });
  const chosen: ConnectorTable | null = form.nativeTableName ? { namespace: form.nativeNamespace, name: form.nativeTableName } : null;
  const columns = useQuery({
    queryKey: [...connectorConnectionKeys.tables(form.nativeConnection), 'columns', chosen ? tableKey(chosen) : ''],
    queryFn: ({ signal }) => api.columns(form.nativeConnection, chosen!, signal),
    enabled: !!form.nativeConnection && !!chosen,
    retry: false,
  });
  // The chosen table stays offered while the list loads, or when the connector no longer lists it.
  const offered = [...(tables.data ?? [])];
  if (chosen && !offered.some((t) => tableKey(t) === tableKey(chosen))) offered.unshift(chosen);
  return (
    <div className="flex flex-col gap-4">
      <Field label={t('datasets.editor.connector.connection')} problem={problems.nativeConnection} hint={connections.length === 0 ? t('datasets.editor.connector.noConnections') : undefined}>
        {(props) => (
          <select {...props} value={form.nativeConnection} onChange={(e) => update({ nativeConnection: e.target.value, nativeNamespace: [], nativeTableName: '' })} className={inputClass}>
            <option value="">{t('datasets.editor.chooseConnection')}</option>
            {connections.map((c) => (
              <option key={c.id} value={c.name}>
                {c.name}
              </option>
            ))}
          </select>
        )}
      </Field>
      {form.nativeConnection && (
        <Field
          label={t('datasets.editor.connector.table')}
          problem={problems.nativeTable}
          hint={tables.isPending ? t('datasets.editor.connector.loadingTables') : tables.isError ? t('datasets.editor.connector.tablesFailed', { message: describeError(tables.error) }) : undefined}
        >
          {(props) => (
            <select
              {...props}
              value={chosen ? tableKey(chosen) : ''}
              onChange={(e) => {
                const picked = offered.find((t) => tableKey(t) === e.target.value);
                update({ nativeNamespace: picked ? [...picked.namespace] : [], nativeTableName: picked?.name ?? '' });
              }}
              className={inputClass}
            >
              <option value="">{t('datasets.editor.connector.chooseTable')}</option>
              {offered.map((table) => (
                <option key={tableKey(table)} value={tableKey(table)}>
                  {tableLabel(table)}
                </option>
              ))}
            </select>
          )}
        </Field>
      )}
      {columns.data && columns.data.length > 0 && (
        <p className="m-0 text-[13px] text-fg-muted">
          {t('datasets.editor.connector.columns', { count: columns.data.length, list: columns.data.map((c) => c.name).join(', ') })}
        </p>
      )}
    </div>
  );
}

/** Whether the connector output is switched on but not filled in yet. */
const outputIncomplete = (o: ConnectorOutput | null) => !!o && (!o.nativeConnection || !o.nativeTable.name.trim());

/**
 * Where the loaded rows are also written (CWBA-628): a table of a connector connection shared with you for Write. Only
 * connectors that replace in one transaction offer REPLACE; the server checks the same, and checks the owner too.
 */
function ConnectorOutputFields({ value, onChange }: { value: ConnectorOutput | null; onChange: (o: ConnectorOutput | null) => void }) {
  const api = useDataSourceSource().connectorConnections!;
  const id = useId();
  const writable = useQuery({ queryKey: connectorConnectionKeys.shared('WRITE'), queryFn: ({ signal }) => api.shared('WRITE', signal), retry: false });
  const connectors = useConnectors();
  const [namespace, setNamespace] = useState(() => (value?.nativeTable.namespace ?? []).join('.'));
  const shared = writable.data?.find((c) => c.name === value?.nativeConnection);
  const caps = connectors.data?.find((c) => c.id === shared?.connector)?.capabilities ?? [];
  const canReplace = caps.includes('replace') && caps.includes('transactions');
  const set = (patch: Partial<ConnectorOutput>) => onChange({ ...(value ?? { nativeConnection: '', nativeTable: { name: '' }, mode: 'APPEND', afterLoad: true }), ...patch });
  const setNamespaceText = (text: string) => {
    setNamespace(text);
    const parts = text.split('.').map((p) => p.trim()).filter(Boolean);
    set({ nativeTable: { ...(parts.length ? { namespace: parts } : {}), name: value?.nativeTable.name ?? '' } });
  };
  return (
    <section aria-labelledby={`${id}-title`} className="flex flex-col gap-3 rounded-card border border-border p-4">
      <h3 id={`${id}-title`} className="m-0 text-[15px] font-bold">
        {t('datasets.editor.output.title')}
      </h3>
      <p className="m-0 text-[13px] text-fg-muted">{t('datasets.editor.output.intro')}</p>
      <Checkbox
        label={t('datasets.editor.output.enabled')}
        checked={!!value}
        onChange={(on) => (on ? set({}) : onChange(null))}
      />
      {value && (
        <>
          <Field
            label={t('datasets.editor.output.connection')}
            problem={!value.nativeConnection ? 'datasets.editor.output.problems.connection' : undefined}
            hint={writable.data?.length === 0 ? t('datasets.editor.output.noConnections') : undefined}
          >
            {(props) => (
              <select {...props} value={value.nativeConnection} onChange={(e) => set({ nativeConnection: e.target.value, mode: 'APPEND' })} className={inputClass}>
                <option value="">{t('datasets.editor.chooseConnection')}</option>
                {(writable.data ?? []).map((c) => (
                  <option key={c.id} value={c.name}>
                    {c.name}
                  </option>
                ))}
                {value.nativeConnection && !writable.data?.some((c) => c.name === value.nativeConnection) && <option value={value.nativeConnection}>{value.nativeConnection}</option>}
              </select>
            )}
          </Field>
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label={t('datasets.editor.output.namespace')} hint={t('datasets.editor.output.namespaceHint')}>
              {(props) => <input {...props} value={namespace} placeholder="analytics" onChange={(e) => setNamespaceText(e.target.value)} className={cn(inputClass, 'font-mono text-[13px]')} />}
            </Field>
            <Field
              label={t('datasets.editor.output.table')}
              hint={t('datasets.editor.output.tableHint')}
              problem={!value.nativeTable.name.trim() ? 'datasets.editor.output.problems.table' : undefined}
            >
              {(props) => (
                <input
                  {...props}
                  value={value.nativeTable.name}
                  placeholder="orders_copy"
                  onChange={(e) => set({ nativeTable: { ...value.nativeTable, name: e.target.value } })}
                  className={cn(inputClass, 'font-mono text-[13px]')}
                />
              )}
            </Field>
          </div>
          <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
            <legend className="mb-1 font-semibold">{t('datasets.editor.output.mode')}</legend>
            {(['APPEND', 'REPLACE'] as const).map((m) => (
              <label key={m} className="flex items-start gap-2">
                <input
                  type="radio"
                  name={`${id}-mode`}
                  checked={value.mode === m}
                  disabled={m === 'REPLACE' && !canReplace}
                  onChange={() => set({ mode: m })}
                  aria-describedby={`${id}-${m}-hint`}
                  className="mt-1 accent-[var(--hx-accent)]"
                />
                <span className="flex flex-col">
                  <span>{t(`datasets.editor.output.modes.${m}`)}</span>
                  <span id={`${id}-${m}-hint`} className="text-[12.5px] text-fg-muted">
                    {m === 'REPLACE' && !canReplace && value.nativeConnection ? t('datasets.editor.output.replaceUnsupported') : t(`datasets.editor.output.modeHints.${m}`)}
                  </span>
                </span>
              </label>
            ))}
          </fieldset>
          <Checkbox label={t('datasets.editor.output.afterLoad')} checked={value.afterLoad ?? false} onChange={(afterLoad) => set({ afterLoad })} />
        </>
      )}
    </section>
  );
}

/** A PDI transformation in the repository (CWBA-78): its path, the step whose rows the dataset reads, its parameters. */
function TransformationFields({ form, update, problems }: { form: DatasetForm; update: (patch: Partial<DatasetForm>) => void; problems: FormProblems }) {
  const api = useDatasetSource();
  const path = form.ktrPath.trim();
  // CWBA-1034: without the Pipelines engine the transformation can't be read or run: the dataset keeps what it last
  // loaded, and says what it needs
  const engines = useEngines();
  const missing = !engines.state('pipelines').runtime;
  const described = useQuery({
    queryKey: datasetKeys.transformation(path),
    queryFn: ({ signal }) => api.describeTransformation(path, signal),
    enabled: !missing && /^\/.+\.ktr$/i.test(path),
    retry: false,
  });
  const params = Object.entries(described.data?.parameters ?? {});
  const live = form.ktrMode === 'LIVE';
  const connections = useConnectionNames(live);
  return (
    <div className="flex flex-col gap-4">
      {missing && (
        <EngineMissing compact engine="pipelines" isAdministrator={engines.isAdministrator}>
          <span className="text-fg-muted">{t('datasets.editor.remote.ktrNeedsPipelines')}</span>
        </EngineMissing>
      )}
      <Field label={t('datasets.editor.remote.ktrPath')} hint={t('datasets.editor.remote.ktrPathHint')} problem={problems.ktrPath}>
        {(props) => <input {...props} value={form.ktrPath} placeholder="/public/etl/orders.ktr" onChange={(e) => update({ ktrPath: e.target.value })} className={cn(inputClass, 'font-mono text-[13px]')} />}
      </Field>
      {described.isError && (
        <p role="alert" className="m-0 text-[13px] text-danger-fg">
          {describeError(described.error)}
        </p>
      )}
      <Field label={t('datasets.editor.remote.ktrStep')} hint={t('datasets.editor.remote.ktrStepHint')} problem={problems.ktrStep}>
        {(props) => (
          <select {...props} value={form.ktrStep} onChange={(e) => update({ ktrStep: e.target.value })} className={inputClass} disabled={!described.data}>
            <option value="">{t('datasets.editor.remote.chooseStep')}</option>
            {(described.data?.steps ?? (form.ktrStep ? [form.ktrStep] : [])).map((step) => (
              <option key={step} value={step}>
                {step}
              </option>
            ))}
          </select>
        )}
      </Field>
      <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
        <legend className="mb-1 font-semibold">{t('datasets.editor.remote.ktrMode')}</legend>
        {(['STAGED', 'LIVE'] as const).map((m) => (
          <label key={m} className="flex items-start gap-2">
            <input type="radio" name="ktrMode" className="mt-1" checked={form.ktrMode === m} onChange={() => update({ ktrMode: m })} />
            <span>
              <span className="font-semibold">{t(`datasets.editor.remote.ktrModes.${m}`)}</span>
              <span className="block text-[12.5px] text-fg-muted">{t(`datasets.editor.remote.ktrModeHints.${m}`)}</span>
            </span>
          </label>
        ))}
      </fieldset>
      {live && (
        <Field
          label={t('datasets.editor.remote.ktrConnection')}
          hint={connections.data?.length === 0 ? t('datasets.editor.remote.noDataServiceConnections') : t('datasets.editor.remote.ktrConnectionHint')}
          problem={problems.ktrConnection}
        >
          {(props) => (
            <select {...props} value={form.ktrConnection} onChange={(e) => update({ ktrConnection: e.target.value })} className={inputClass}>
              <option value="">{t('datasets.editor.remote.chooseConnection')}</option>
              {(connections.data ?? (form.ktrConnection ? [form.ktrConnection] : [])).map((c) => (
                <option key={c} value={c}>
                  {c}
                </option>
              ))}
            </select>
          )}
        </Field>
      )}
      {live && params.length > 0 && <p className="m-0 text-[13px] text-fg-muted">{t('datasets.editor.remote.ktrLiveParameters')}</p>}
      {!live && params.length > 0 && (
        <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
          <legend className="mb-1 font-semibold">{t('datasets.editor.remote.ktrParameters')}</legend>
          {params.map(([name, def]) => (
            <label key={name} className="flex items-center gap-3">
              <span className="w-40 shrink-0 font-mono text-[12.5px]">{name}</span>
              <input
                aria-label={t('datasets.editor.remote.ktrParameterNamed', { name })}
                value={form.ktrParameters[name] ?? ''}
                placeholder={def ?? ''}
                onChange={(e) => update({ ktrParameters: { ...form.ktrParameters, [name]: e.target.value } })}
                className={inputClass}
              />
            </label>
          ))}
        </fieldset>
      )}
    </div>
  );
}

/** A file in cloud storage (a VFS connection's folder, the newest file matching a pattern), or a REST path on an API connection. */
function RemoteFields({ form, update, problems }: { form: DatasetForm; update: (patch: Partial<DatasetForm>) => void; problems: FormProblems }) {
  const api = useDatasetSource();
  const connections = useQuery({ queryKey: datasetKeys.fileConnections, queryFn: ({ signal }) => api.fileConnections(signal), enabled: form.origin === 'CLOUD' });
  const apis = useQuery({ queryKey: datasetKeys.apiConnections, queryFn: ({ signal }) => api.apiConnections(signal), enabled: form.origin === 'API' });
  const session = useSession();
  const folder = form.remoteFolder.trim().replace(/\/+$/, '');
  const files = useQuery({
    queryKey: datasetKeys.remoteFiles(form.remoteConnection, folder, form.remotePattern.trim()),
    queryFn: ({ signal }) => api.remoteFiles(form.remoteConnection, folder, form.remotePattern.trim(), signal),
    enabled: form.origin === 'CLOUD' && !!form.remoteConnection,
    retry: false,
  });
  // Browsing under the connection's root (CWBA-367): the subfolders of the folder typed so far.
  const folders = useQuery({
    queryKey: datasetKeys.remoteFolders(form.remoteConnection, folder),
    queryFn: ({ signal }) => api.remoteFolders(form.remoteConnection, folder, signal),
    enabled: form.origin === 'CLOUD' && !!form.remoteConnection,
    retry: false,
  });
  if (form.origin === 'KTR') return <TransformationFields form={form} update={update} problems={problems} />;
  if (form.origin === 'API') {
    const chosen = apis.data?.find((a) => a.name === form.apiConnection);
    return (
      <div className="flex flex-col gap-4">
        <Field
          label={t('datasets.editor.remote.apiConnection')}
          problem={problems.apiConnection}
          hint={apis.data?.length === 0 ? t('datasets.editor.remote.noApiConnections') : chosen ? chosen.baseUrl : undefined}
        >
          {(props) => (
            <select {...props} value={form.apiConnection} onChange={(e) => update({ apiConnection: e.target.value })} className={inputClass}>
              <option value="">{t('datasets.editor.chooseConnection')}</option>
              {(apis.data ?? []).map((a) => (
                <option key={a.name} value={a.name}>
                  {a.name}
                </option>
              ))}
            </select>
          )}
        </Field>
        <Field label={t('datasets.editor.remote.apiPath')} hint={t('datasets.editor.remote.apiPathHint')} problem={problems.apiPath}>
          {(props) => <input {...props} value={form.apiPath} placeholder="/v1/orders?status=open" onChange={(e) => update({ apiPath: e.target.value })} className={cn(inputClass, 'font-mono text-[13px]')} />}
        </Field>
      </div>
    );
  }
  return (
    <div className="flex flex-col gap-4">
      <Field
        label={t('datasets.editor.remote.connection')}
        problem={problems.remoteConnection}
        hint={
          connections.data?.length === 0
            ? session.data?.isAdministrator
              ? t('datasets.editor.remote.noConnectionsAdmin')
              : t('datasets.editor.remote.noConnections')
            : undefined
        }
      >
        {(props) => (
          <select {...props} value={form.remoteConnection} onChange={(e) => update({ remoteConnection: e.target.value })} className={inputClass}>
            <option value="">{t('datasets.editor.chooseConnection')}</option>
            {(connections.data ?? []).map((c) => (
              <option key={c.name} value={c.name}>
                {c.type ? `${c.name} (${c.type})` : c.name}
              </option>
            ))}
          </select>
        )}
      </Field>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label={t('datasets.editor.remote.folder')} hint={t('datasets.editor.remote.folderHint')} problem={problems.remoteFolder}>
          {(props) => <input {...props} value={form.remoteFolder} placeholder="sales/daily" onChange={(e) => update({ remoteFolder: e.target.value })} className={inputClass} />}
        </Field>
        <Field label={t('datasets.editor.remote.pattern')} hint={t('datasets.editor.remote.patternHint')}>
          {(props) => <input {...props} value={form.remotePattern} placeholder="orders-*.csv" onChange={(e) => update({ remotePattern: e.target.value })} className={inputClass} />}
        </Field>
      </div>
      {form.remoteConnection && (folder || (folders.data?.length ?? 0) > 0) && (
        <nav aria-label={t('datasets.editor.remote.folders')} className="flex flex-wrap items-center gap-1.5 text-[13px]">
          <span className="font-semibold text-fg-soft">{t('datasets.editor.remote.folders')}:</span>
          <span className="font-mono text-fg-muted">/{folder}</span>
          {folder && (
            <Button size="sm" variant="ghost" onClick={() => update({ remoteFolder: folder.includes('/') ? folder.slice(0, folder.lastIndexOf('/')) : '' })}>
              {t('datasets.editor.remote.up')}
            </Button>
          )}
          {(folders.data ?? []).map((name) => (
            <Button
              key={name}
              size="sm"
              variant="secondary"
              aria-label={t('datasets.editor.remote.openFolder', { name })}
              onClick={() => update({ remoteFolder: folder ? `${folder}/${name}` : name })}
            >
              {name}/
            </Button>
          ))}
        </nav>
      )}
      <Checkbox label={t('datasets.editor.remote.onlyNew')} checked={form.onlyNew} onChange={(onlyNew) => update({ onlyNew })} />
      {files.isError ? (
        <p role="alert" className="m-0 text-[13px] text-danger-fg">
          {describeError(files.error)}
        </p>
      ) : (
        files.data && (
          <section aria-label={t('datasets.editor.remote.found')} className="flex flex-col gap-1">
            <p className="m-0 text-[13px] font-semibold">
              {files.data.length === 0 ? t('datasets.editor.remote.noFiles') : t('datasets.editor.remote.newest', { name: files.data[0]!.name, count: files.data.length })}
            </p>
            <ul className="m-0 flex list-none flex-col gap-0.5 p-0 text-[12.5px] text-fg-muted">
              {files.data.slice(0, 5).map((f) => (
                <li key={f.name}>
                  {f.name} · {formatDateTime(new Date(f.modified))}
                </li>
              ))}
            </ul>
          </section>
        )
      )}
    </div>
  );
}

function FileFields({
  form,
  file,
  onFile,
  update,
  problem,
}: {
  form: DatasetForm;
  file: File | null;
  onFile: (file: File | null) => void;
  update: (patch: Partial<DatasetForm>) => void;
  problem?: MessageKey;
}) {
  return (
    <div className="flex flex-col gap-4">
      <Field
        label={t('datasets.editor.file')}
        problem={problem}
        hint={
          file
            ? t('datasets.editor.chosenFile', { name: file.name })
            : form.filePath
              ? `${t('datasets.editor.currentFile', { name: form.fileName || form.filePath })} ${t('datasets.editor.replaceFile')}`
              : undefined
        }
      >
        {(props) => (
          <input
            {...props}
            type="file"
            accept=".csv,.txt,.xlsx,.parquet,.json,application/json,text/csv,text/plain,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            onChange={(e) => onFile(e.target.files?.[0] ?? null)}
            className="text-fg file:mr-3 file:h-9 file:cursor-pointer file:rounded-control file:border file:border-border-strong file:bg-surface file:px-3 file:font-semibold file:text-fg"
          />
        )}
      </Field>
      {/* A Parquet file names its columns itself. */}
      {form.format !== 'PARQUET' && (
        <Checkbox label={t('datasets.editor.headerRow')} checked={form.headerRow} onChange={(headerRow) => update({ headerRow })} />
      )}
      {form.format === 'CSV' && (
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label={t('datasets.editor.delimiter')}>
            {(props) => (
              <select {...props} value={form.delimiter} onChange={(e) => update({ delimiter: e.target.value })} className={inputClass}>
                {DELIMITERS.map((d) => (
                  <option key={d.label} value={d.value}>
                    {t(d.label)}
                  </option>
                ))}
              </select>
            )}
          </Field>
          <Field label={t('datasets.editor.encoding')}>
            {(props) => (
              <select {...props} value={form.encoding} onChange={(e) => update({ encoding: e.target.value })} className={inputClass}>
                {ENCODINGS.map((enc) => (
                  <option key={enc || 'auto'} value={enc}>
                    {enc || t('datasets.editor.encodingAuto')}
                  </option>
                ))}
              </select>
            )}
          </Field>
        </div>
      )}
    </div>
  );
}

/** A workbook's sheet and the row its table starts at; applying them previews again. */
function WorkbookBar({
  sheets,
  sheet,
  startRow,
  busy,
  onApply,
}: {
  sheets: string[];
  sheet: string;
  startRow: number;
  busy: boolean;
  onApply: (sheet: string, startRow: number) => void;
}) {
  const [chosen, setChosen] = useState(sheet || sheets[0] || '');
  const [row, setRow] = useState(String(startRow || 1));
  const n = Math.max(1, Math.floor(Number(row)) || 1);
  return (
    <div className="flex flex-wrap items-end gap-3 rounded-card bg-divider/40 p-3">
      <Field label={t('datasets.editor.sheet')}>
        {(props) => (
          <select {...props} value={chosen} onChange={(e) => setChosen(e.target.value)} className={cn(inputClass, 'w-auto min-w-[180px]')}>
            {sheets.map((s) => (
              <option key={s} value={s}>
                {s}
              </option>
            ))}
          </select>
        )}
      </Field>
      <Field label={t('datasets.editor.startRow')} hint={t('datasets.editor.startRowHint')}>
        {(props) => <input {...props} type="number" min={1} value={row} onChange={(e) => setRow(e.target.value)} className={cn(inputClass, 'w-28')} />}
      </Field>
      <Button size="sm" disabled={busy} onClick={() => onApply(chosen, n)}>
        {t('datasets.editor.previewAgain')}
      </Button>
    </div>
  );
}

function ColumnsTable({
  rows,
  onChange,
  profiles,
  profileState,
}: {
  rows: ColumnRow[];
  onChange: (rows: ColumnRow[]) => void;
  profiles?: Map<string, ColumnProfile>;
  profileState: 'loading' | 'error' | 'ready';
}) {
  const set = (i: number, patch: Partial<ColumnRow>) => onChange(rows.map((r, j) => (j === i ? { ...r, ...patch } : r)));
  // Columns whose description, other names and format are open for editing (CWBA-74).
  const [describing, setDescribing] = useState<string[]>([]);
  const detailControl = 'h-8 rounded-control border border-border bg-surface px-2 text-fg';
  return (
    <div className="overflow-x-auto rounded-card border border-border">
      <table className="w-full border-collapse text-left text-[13.5px]">
        <thead className="bg-divider/50 text-[12px] font-semibold text-fg-muted uppercase">
          <tr>
            <th className="w-16 px-3 py-2">{t('datasets.editor.include')}</th>
            <th className="px-3 py-2">{t('datasets.editor.column')}</th>
            <th className="px-3 py-2">{t('datasets.editor.label')}</th>
            <th className="px-3 py-2">{t('datasets.editor.type')}</th>
            <th className="w-20 px-3 py-2">{t('datasets.editor.hidden')}</th>
            <th className="px-3 py-2">{t('datasets.profile.title')}</th>
            <th className="w-24 px-3 py-2" />
          </tr>
        </thead>
        <tbody>
          {rows.map((r, i) => {
            const key = `${r.table ?? ''}.${r.sourceName}`;
            const open = describing.includes(key);
            return (
            <Fragment key={key}>
            <tr className={cn('border-t border-divider', !r.keep && 'text-fg-muted')}>
              <td className="px-3 py-1.5">
                <Checkbox aria-label={t('datasets.editor.includeNamed', { name: r.sourceName })} checked={r.keep} onChange={(keep) => set(i, { keep })} />
              </td>
              <td className="px-3 py-1.5">
                <span className="font-mono text-[12.5px]">{r.sourceName}</span>
                {r.change && <ChangeBadge row={r} />}
                {r.table && <span className="block text-[12px] text-fg-muted">{r.table}</span>}
              </td>
              <td className="px-3 py-1.5">
                <input
                  aria-label={t('datasets.editor.labelNamed', { name: r.sourceName })}
                  value={r.label}
                  placeholder={r.sourceName}
                  disabled={!r.keep}
                  onChange={(e) => set(i, { label: e.target.value })}
                  className="h-8 w-full min-w-[140px] rounded-control border border-border bg-surface px-2 text-fg disabled:opacity-60"
                />
              </td>
              <td className="px-3 py-1.5">
                <select
                  aria-label={t('datasets.editor.typeNamed', { name: r.sourceName })}
                  value={r.type}
                  disabled={!r.keep}
                  onChange={(e) => set(i, { type: e.target.value as ColumnType })}
                  className="h-8 rounded-control border border-border bg-surface px-2 text-fg disabled:opacity-60"
                >
                  {COLUMN_TYPES.map((type) => (
                    <option key={type} value={type}>
                      {t(`datasets.editor.types.${type}`)}
                    </option>
                  ))}
                </select>
                {r.type === 'STRING' && isYearMonth(profiles?.get(`${r.table ?? ''}\u0000${r.sourceName}`)) && (
                  <p className="m-0 mt-1 max-w-[220px] text-[12px] text-fg-muted">{t('datasets.editor.yearMonthHint')}</p>
                )}
              </td>
              <td className="px-3 py-1.5">
                <Checkbox
                  aria-label={t('datasets.editor.hiddenNamed', { name: r.sourceName })}
                  checked={!!r.hidden}
                  disabled={!r.keep}
                  onChange={(hidden) => set(i, { hidden })}
                />
              </td>
              <td className="px-3 py-1.5 align-top">
                <ProfileCell profile={profiles?.get(`${r.table ?? ''}\u0000${r.sourceName}`)} type={r.type} state={profileState} />
              </td>
              <td className="px-3 py-1.5">
                <button
                  type="button"
                  aria-expanded={open}
                  aria-label={t('datasets.editor.field.detailsNamed', { name: r.sourceName })}
                  disabled={!r.keep}
                  onClick={() => setDescribing((d) => (open ? d.filter((x) => x !== key) : [...d, key]))}
                  className="h-8 rounded-control px-2 text-[12.5px] font-semibold text-fg-soft hover:bg-divider disabled:opacity-60"
                >
                  {t('datasets.editor.field.details')}
                </button>
              </td>
            </tr>
            {open && r.keep && (
              <tr className="align-top">
                <td />
                <td colSpan={6} className="px-3 pb-2">
                  <div className="flex flex-wrap gap-2">
                    <input
                      aria-label={t('datasets.editor.field.descriptionNamed', { name: r.sourceName })}
                      value={r.description ?? ''}
                      placeholder={t('datasets.editor.description')}
                      onChange={(e) => set(i, { description: e.target.value || undefined })}
                      className={cn(detailControl, 'min-w-[220px] flex-1')}
                    />
                    <input
                      aria-label={t('datasets.editor.field.synonymsNamed', { name: r.sourceName })}
                      value={(r.synonyms ?? []).join(', ')}
                      placeholder={t('datasets.editor.field.synonymsHint')}
                      onChange={(e) => set(i, { synonyms: e.target.value.split(',').map((x) => x.trimStart()) })}
                      onBlur={(e) => set(i, { synonyms: synonymsFrom(e.target.value) })}
                      className={cn(detailControl, 'min-w-[220px] flex-1')}
                    />
                    <input
                      aria-label={t('datasets.editor.field.formatNamed', { name: r.sourceName })}
                      value={r.format ?? ''}
                      placeholder={r.type === 'DATE' ? 'yyyy-MM-dd' : '#,##0.00'}
                      onChange={(e) => set(i, { format: e.target.value || undefined })}
                      className={cn(detailControl, 'w-28 font-mono text-[12.5px]')}
                    />
                  </div>
                </td>
              </tr>
            )}
            </Fragment>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

/** What the source changed about a column since the dataset was saved. */
function ChangeBadge({ row }: { row: ColumnRow }) {
  const text =
    row.change === 'new'
      ? t('datasets.editor.changes.new')
      : row.change === 'renamed'
        ? t('datasets.editor.changes.renamed', { name: row.was?.sourceName ?? '' })
        : t('datasets.editor.changes.retyped', { type: t(`datasets.editor.types.${row.was?.type ?? 'STRING'}`) });
  return (
    <span className={cn('ml-2 rounded-full px-2 py-0.5 text-[12px] font-semibold', row.change === 'new' ? 'bg-accent-soft text-accent' : 'bg-warning-soft text-warning-fg')}>
      {text}
    </span>
  );
}

/** The stored columns the source no longer has: for each, the new column it became, or remove it. */
function SourceChanges({
  missing,
  rows,
  choices,
  onChoose,
  onAccept,
}: {
  missing: MissingColumn[];
  rows: ColumnRow[];
  choices: Record<string, string | null>;
  onChoose: (m: MissingColumn, target: string | null) => void;
  onAccept: () => void;
}) {
  const REMOVE = '\u0000remove';
  const pending = missing.some((m) => !(m.column.name in choices) && m.suggestion);
  return (
    <section aria-label={t('datasets.editor.changes.title')} className="flex flex-col gap-3 rounded-card border border-warning-border bg-warning-soft/40 p-4">
      <div className="flex flex-wrap items-start gap-3">
        <AlertTriangle size={18} aria-hidden="true" className="mt-0.5 shrink-0 text-warning-fg" />
        <div className="flex min-w-0 flex-1 flex-col gap-1">
          <h2 className="m-0 text-[14px] font-bold">{t('datasets.editor.changes.title')}</h2>
          <p className="m-0 text-[13px] text-fg-soft">{t('datasets.editor.changes.intro', { count: missing.length })}</p>
        </div>
        {pending && (
          <Button size="sm" onClick={onAccept}>
            {t('datasets.editor.changes.acceptSuggestions')}
          </Button>
        )}
      </div>
      <ul className="m-0 flex list-none flex-col gap-2 p-0">
        {missing.map((m) => {
          const table = m.column.table ?? '';
          // New columns of its table that no other gone column has taken.
          const options = rows.filter((r) => (r.table ?? '') === table && (isUnclaimed(r) || (r.change === 'renamed' && r.from === m.column.name)));
          const fresh = (r: ColumnRow) => (r.change === 'renamed' ? r.fresh!.sourceName : r.sourceName);
          const choice = choices[m.column.name];
          const value = m.column.name in choices ? (choice ?? REMOVE) : '';
          const name = m.column.sourceName ?? m.column.name;
          return (
            <li key={m.column.name} className="flex flex-wrap items-center gap-3 rounded-control bg-surface px-3 py-2">
              <div className="flex min-w-[200px] flex-1 flex-col">
                <span className="font-mono text-[12.5px]">
                  {t('datasets.editor.changes.gone', { name, type: t(`datasets.editor.types.${m.column.type}`) })}
                  {m.column.table && <span className="ml-2 font-sans text-[12px] text-fg-muted">{m.column.table}</span>}
                </span>
                <span className="text-[12px] text-fg-muted">
                  {m.uses.length === 0
                    ? t('datasets.editor.changes.unused')
                    : t('datasets.editor.changes.usedBy', {
                        list: m.uses.map((u) => t(u.kind === 'dimension' ? 'datasets.editor.changes.dimension' : 'datasets.editor.changes.measure', { name: u.name })).join(', '),
                      })}
                </span>
              </div>
              <select
                aria-label={t('datasets.editor.changes.choice', { name })}
                value={value}
                onChange={(e) => onChoose(m, e.target.value === REMOVE ? null : e.target.value)}
                className={cn('h-8 rounded-control border bg-surface px-2 text-fg', value === '' ? 'border-warning-border' : 'border-border')}
              >
                {value === '' && <option value="">{t('datasets.editor.changes.choose')}</option>}
                {options.map((r) => {
                  const source = fresh(r);
                  return (
                    <option key={source} value={source}>
                      {source === m.suggestion ? t('datasets.editor.changes.suggested', { name: source }) : source}
                    </option>
                  );
                })}
                <option value={REMOVE}>{t('datasets.editor.changes.remove')}</option>
              </select>
            </li>
          );
        })}
      </ul>
    </section>
  );
}

function SampleGrid({ sample, table }: { sample: Sample; table?: string }) {
  return (
    <div className="flex flex-col gap-2">
      <h2 className="m-0 text-[14px] font-bold">{table ? t('datasets.editor.sampleTitleOf', { table }) : t('datasets.editor.sampleTitle')}</h2>
      {sample.rows.length === 0 ? (
        <p className="m-0 text-fg-muted">{t('datasets.editor.noRows')}</p>
      ) : (
        <div className="max-h-[360px] overflow-auto rounded-card border border-border">
          <table className="w-full border-collapse text-left font-mono text-[12.5px]">
            <thead className="sticky top-0 bg-surface">
              <tr>
                {sample.columns.map((c) => (
                  <th
                    key={`${c.table ?? ''}.${c.name}`}
                    className={cn('border-b border-divider px-3 py-2 whitespace-nowrap', (c.type === 'INTEGER' || c.type === 'DECIMAL') && 'text-right')}
                  >
                    {c.name}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {sample.rows.slice(0, PREVIEW_ROWS).map((row, i) => (
                <tr key={i} className="border-t border-divider">
                  {row.map((v, j) => (
                    <td key={j} className={cn('px-3 py-1.5 whitespace-nowrap', typeof v === 'number' && 'text-right', v === null && 'text-fg-muted')}>
                      {v === null ? '—' : String(v)}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {(sample.truncated || sample.rows.length > PREVIEW_ROWS) && <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.editor.sampleMore')}</p>}
    </div>
  );
}

function ErrorPanel({ error }: { error: unknown }) {
  const stale = error instanceof DatasetError && error.code === 'stale-version';
  const problemList = error instanceof DatasetError ? error.problems : [];
  return (
    <div role="alert" className="flex flex-col gap-1.5 rounded-card border border-danger-fg/30 bg-danger-bg px-4 py-3 text-danger-fg">
      <p className="m-0 font-semibold">{stale ? t('datasets.errors.stale') : describeError(error)}</p>
      {problemList.length > 1 && (
        <ul className="m-0 flex list-disc flex-col gap-0.5 pl-5 text-[13px]">
          {problemList.map((p) => (
            <li key={`${p.path}:${p.message}`}>
              {p.path ? <code>{p.path}</code> : null} {p.message}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

type FieldProps = { id: string; 'aria-describedby'?: string; 'aria-invalid'?: boolean };

function Field({ label, hint, problem, children }: { label: string; hint?: string; problem?: MessageKey; children: (props: FieldProps) => ReactNode }) {
  const id = useId();
  const described = [hint ? `${id}-hint` : '', problem ? `${id}-problem` : ''].filter(Boolean).join(' ') || undefined;
  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="font-semibold">
        {label}
      </label>
      {children({ id, 'aria-describedby': described, 'aria-invalid': problem ? true : undefined })}
      {hint && (
        <span id={`${id}-hint`} className="text-[12.5px] text-fg-muted">
          {hint}
        </span>
      )}
      {problem && (
        <span id={`${id}-problem`} className="text-[12.5px] text-danger-fg">
          {t(problem)}
        </span>
      )}
    </div>
  );
}

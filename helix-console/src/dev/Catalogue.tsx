/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState, type ReactNode } from 'react';
import { Bell, Pencil, Trash2 } from 'lucide-react';
import {
  Button,
  Card,
  Checkbox,
  ConfirmDialog,
  Dialog,
  IconButton,
  Input,
  Menu,
  Select,
  Switch,
  Tabs,
  Textarea,
  toast,
  Tooltip,
  type ButtonVariant,
} from '@helix/ui';

/*
 * The @helix/ui components in one page, for development only (npm run dev, /pentaho/console/dev/catalogue): never in
 * the production build (router.tsx adds the route only when import.meta.env.DEV). Texts are English on purpose: this
 * page is for the people who build the console. Switch light, dark and compact at the top, as the account menu does.
 */

type Theme = 'light' | 'dark';
type Density = 'comfortable' | 'compact';

const VARIANTS: ButtonVariant[] = ['primary', 'secondary', 'ghost', 'danger', 'danger-outline'];

function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <Card className="flex flex-col gap-3 p-5">
      <h2 className="m-0 text-base font-bold">{title}</h2>
      <div className="flex flex-wrap items-start gap-3">{children}</div>
    </Card>
  );
}

export function Catalogue() {
  const [theme, setTheme] = useState<Theme>(() => (document.documentElement.dataset.theme === 'dark' ? 'dark' : 'light'));
  const [density, setDensity] = useState<Density>(() => (document.documentElement.dataset.density === 'compact' ? 'compact' : 'comfortable'));
  const [checked, setChecked] = useState(true);
  const [on, setOn] = useState(false);
  const [tab, setTab] = useState<'one' | 'two'>('one');
  const [dialog, setDialog] = useState(false);
  const [confirm, setConfirm] = useState(false);

  useEffect(() => {
    const root = document.documentElement;
    const before = { theme: root.dataset.theme, density: root.dataset.density };
    root.dataset.theme = theme;
    if (density === 'compact') root.dataset.density = 'compact';
    else delete root.dataset.density;
    return () => {
      if (before.theme) root.dataset.theme = before.theme;
      else delete root.dataset.theme;
      if (before.density) root.dataset.density = before.density;
      else delete root.dataset.density;
    };
  }, [theme, density]);

  return (
    <div className="flex flex-col gap-5 pt-1">
      <header className="flex flex-wrap items-end gap-3">
        <h1 className="m-0 flex-1 text-[28px] font-extrabold tracking-[-0.02em]">Component catalogue</h1>
        <label className="flex items-center gap-2">
          Theme
          <Select value={theme} onChange={(e) => setTheme(e.target.value as Theme)}>
            <option value="light">Light</option>
            <option value="dark">Dark</option>
          </Select>
        </label>
        <label className="flex items-center gap-2">
          Density
          <Select value={density} onChange={(e) => setDensity(e.target.value as Density)}>
            <option value="comfortable">Comfortable</option>
            <option value="compact">Compact</option>
          </Select>
        </label>
      </header>

      <Section title="Button">
        {VARIANTS.map((v) => (
          <Button key={v} variant={v}>
            {v}
          </Button>
        ))}
        <Button size="sm">Small</Button>
        <Button disabled>Disabled</Button>
        <IconButton aria-label="Edit">
          <Pencil size={16} aria-hidden="true" />
        </IconButton>
        <IconButton aria-label="Delete" variant="ghost" className="text-danger-fg">
          <Trash2 size={16} aria-hidden="true" />
        </IconButton>
      </Section>

      <Section title="Input, Textarea, Select">
        <label className="flex flex-col gap-1">
          Name (md)
          <Input placeholder="Placeholder" />
        </label>
        <label className="flex flex-col gap-1">
          Filter (sm)
          <Input size="sm" defaultValue="sales" />
        </label>
        <label className="flex flex-col gap-1">
          In a table (xs)
          <Input size="xs" defaultValue="42" />
        </label>
        <label className="flex flex-col gap-1">
          Invalid
          <Input invalid defaultValue="not a port" />
        </label>
        <label className="flex flex-col gap-1">
          Disabled
          <Input disabled defaultValue="locked" />
        </label>
        <label className="flex flex-col gap-1">
          Mono
          <Input mono defaultValue="0 0 6 * * ?" />
        </label>
        <label className="flex flex-col gap-1">
          Select
          <Select size="md" defaultValue="b">
            <option value="a">First</option>
            <option value="b">Second</option>
          </Select>
        </label>
        <label className="flex w-80 flex-col gap-1">
          Textarea
          <Textarea rows={3} defaultValue="Several lines of text." />
        </label>
      </Section>

      <Section title="Checkbox, Switch">
        <Checkbox label="A checkbox" checked={checked} onChange={setChecked} />
        <Checkbox label="Disabled" checked={false} onChange={() => {}} disabled />
        <Switch label="A switch" description="With a description" checked={on} onChange={setOn} />
      </Section>

      <Section title="Tooltip">
        <Tooltip content="Applies at the next start of the server">
          <Button>Hover or focus me</Button>
        </Tooltip>
        <Tooltip content="Below the control" side="bottom">
          <IconButton aria-label="Notifications">
            <Bell size={16} aria-hidden="true" />
          </IconButton>
        </Tooltip>
      </Section>

      <Section title="Menu, Tabs, Toast">
        <Menu
          trigger={(props) => <Button {...props}>Menu</Button>}
          items={[
            { label: 'Open', onSelect: () => toast('Open') },
            { label: 'Rename', onSelect: () => toast('Rename') },
            { label: 'Archive', disabled: true, reason: 'Why it is disabled', onSelect: () => {} },
            { label: 'Delete', tone: 'danger', separatorBefore: true, onSelect: () => toast('Delete', { tone: 'danger' }) },
          ]}
        />
        <Tabs
          label="Example tabs"
          tabs={[
            { id: 'one' as const, label: 'One' },
            { id: 'two' as const, label: 'Two' },
          ]}
          value={tab}
          onChange={setTab}
        >
          {(id) => <p className="m-0 pt-2 text-fg-muted">Panel {id}</p>}
        </Tabs>
        <Button onClick={() => toast('Saved')}>Toast</Button>
        <Button onClick={() => toast('Could not save', { tone: 'danger' })}>Danger toast</Button>
      </Section>

      <Section title="Dialog, ConfirmDialog">
        <Button onClick={() => setDialog(true)}>Dialog</Button>
        <Button variant="danger-outline" onClick={() => setConfirm(true)}>
          Confirm
        </Button>
        <Dialog open={dialog} onClose={() => setDialog(false)} title="A dialog" description="What happens and what it affects." actions={<Button onClick={() => setDialog(false)}>Close</Button>} />
        <ConfirmDialog
          open={confirm}
          title="Delete 3 schedules?"
          description="They stop running. This can’t be undone."
          confirmLabel="Delete 3 schedules"
          cancelLabel="Cancel"
          tone="danger"
          onConfirm={() => setConfirm(false)}
          onClose={() => setConfirm(false)}
        />
      </Section>
    </div>
  );
}

/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from 'react';
import { beforeAll, describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { RecurrenceFields, zoneChoices } from './RecurrenceFields';
import { browserTimeZone, clockTime, newScheduleForm, type Recurrence } from './schedule-form';
import { applyLanguage, loadTexts } from '../../i18n';

beforeAll(async () => {
  await applyLanguage('en');
  await loadTexts('schedules');
});

/* CWBA-785 (S3): common repeats first, a searchable time zone, and times in the user's clock format. */

function Harness({ start }: { start?: Partial<Recurrence> }) {
  const [value, setValue] = useState<Recurrence>({ ...newScheduleForm('/public/a.prpt', '/home/admin'), ...start });
  return (
    <>
      <RecurrenceFields value={value} onChange={(patch) => setValue((v) => ({ ...v, ...patch }))} />
      <output aria-label="zone">{value.timeZone}</output>
      <output aria-label="repeat">{value.repeat}</output>
    </>
  );
}

describe('the schedule "when" fields (CWBA-785)', () => {
  it('offers the browser zone first, then the schedule zone, then UTC', () => {
    const all = ['Africa/Abidjan', 'America/New_York', 'Europe/Berlin', 'UTC'];
    const zones = zoneChoices('Europe/Berlin', all);
    expect(zones[0]).toBe(browserTimeZone());
    expect(zones).toContain('Europe/Berlin');
    expect(zones.indexOf('Europe/Berlin')).toBeLessThan(zones.indexOf('Africa/Abidjan'));
    expect(zones.indexOf('UTC')).toBeLessThan(zones.indexOf('Africa/Abidjan'));
    expect(new Set(zones).size).toBe(zones.length);
  });

  it('writes a time of day the way the language does', () => {
    expect(clockTime('21:00')).toBe('9:00 PM');
    expect(clockTime('07:05')).toBe('7:05 AM');
    expect(clockTime('nonsense')).toBe('nonsense');
  });

  it('shows Once, Daily, Weekly and Monthly, with the rest behind More', async () => {
    const user = userEvent.setup();
    render(<Harness />);
    expect(screen.getAllByRole('radio').map((r) => (r as HTMLInputElement).value)).toEqual(['once', 'daily', 'weekly', 'monthly']);
    await user.click(screen.getByRole('button', { name: 'More' }));
    expect(screen.getByRole('radio', { name: 'Cron expression' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Fewer' }));
    expect(screen.queryByRole('radio', { name: 'Cron expression' })).not.toBeInTheDocument();
  });

  it('shows every repeat when the schedule already uses a rare one', () => {
    render(<Harness start={{ repeat: 'hours', interval: 2 }} />);
    expect(screen.getByRole('radio', { name: 'Every few hours' })).toBeChecked();
    expect(screen.queryByRole('button', { name: 'More' })).not.toBeInTheDocument();
  });

  it('takes a time zone typed by name, and puts back the zone when the text is not one', async () => {
    const user = userEvent.setup();
    render(<Harness start={{ timeZone: 'UTC' }} />);
    const zone = screen.getByLabelText('Time zone');
    await user.clear(zone);
    await user.type(zone, 'America/New York');
    expect(screen.getByLabelText('zone')).toHaveTextContent('America/New_York');
    await user.clear(zone);
    await user.type(zone, 'Atlantis');
    await user.tab();
    expect(zone).toHaveValue('America/New York');
    expect(screen.getByLabelText('zone')).toHaveTextContent('America/New_York');
  });
});

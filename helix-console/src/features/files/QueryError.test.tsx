/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import { ApiError } from '../../api/http';
import { QueryError } from './QueryError';

describe('QueryError', () => {
  it('signs in by reloading this page, so the server brings the user back here (CWBA-290)', () => {
    window.history.pushState({}, '', '/pentaho/console/files?path=%2Fpublic');
    render(<QueryError error={new ApiError(401, '/pentaho/api/x', 'signed out')} onRetry={() => {}} />);
    expect(screen.getByRole('link', { name: 'Sign in' })).toHaveAttribute('href', window.location.href);
    expect(window.location.href).toContain('/pentaho/console/files?path=%2Fpublic');
  });
});

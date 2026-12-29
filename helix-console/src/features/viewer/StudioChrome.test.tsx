/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import { renderApp } from '../../test/render-app';
import { isStudioPerspective, isStudioToolUrl } from './studio-tools';

/* CWBA-780: one Save set. Around a Studio tool the console adds no Refresh, Edit, Save, Save as, Print or Open in new window. */
describe('Studio tools keep their own title bar', () => {
  it('knows a Studio tool by its address or its perspective', () => {
    expect(isStudioToolUrl('/pentaho/api/repos/analytics-studio/studio.new?type=analysis')).toBe(true);
    expect(isStudioToolUrl('/pentaho/api/repos/studio-pipelines/pipelines.edit')).toBe(true);
    expect(isStudioToolUrl('/pentaho/content/studio-models/models.edit')).toBe(true);
    expect(isStudioToolUrl('/pentaho/api/repos/wcdf/new')).toBe(false);
    expect(isStudioToolUrl('/pentaho/api/repos/%3Apublic%3Ax.xview/xview.view')).toBe(true);
    expect(isStudioToolUrl('/pentaho/api/repos/%3Apublic%3Ax.ktr/ktr.edit')).toBe(true);
    expect(isStudioToolUrl('/pentaho/api/repos/%3Apublic%3Ax.ktr/viewer')).toBe(false);
    expect(isStudioToolUrl('/pentaho/api/repos/%3Apublic%3Ax.wcdf/wcdf.edit')).toBe(false);
    expect(isStudioPerspective('xview', 'xview.view')).toBe(true);
    expect(isStudioPerspective('ktr', 'ktr.edit')).toBe(true);
    expect(isStudioPerspective('ktr', 'viewer')).toBe(false);
    expect(isStudioPerspective('wcdf', 'wcdf.edit')).toBe(false);
  });

  it('shows no console actions around a saved analysis, but keeps Share', async () => {
    await renderApp('/view?path=/public/Steel Wheels/Analyses/Sales.xview');
    expect(await screen.findByTitle('Sales')).toHaveAttribute('src', expect.stringContaining('/xview.view'));
    expect(screen.queryByRole('toolbar', { name: 'Content' })).not.toBeInTheDocument();
    for (const name of ['Refresh', 'Edit', 'Print', 'Save']) expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Share' })).toBeInTheDocument();
  });

  it('gives a new Studio tool the whole page, named by its tab', async () => {
    await renderApp('/content?url=/pentaho/api/repos/analytics-studio/studio.new%3Ftype%3Danalysis&title=New analysis');
    await screen.findByTitle('New analysis');
    expect(screen.getByRole('heading', { level: 1, name: 'New analysis' })).toHaveClass('sr-only');
    expect(screen.queryByRole('button', { name: 'Refresh' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /Open in new window/ })).not.toBeInTheDocument();
  });

  it('keeps the actions for other plugin pages', async () => {
    await renderApp('/content?url=/pentaho/api/repos/wcdf/new&title=Old dashboard');
    await screen.findByTitle('Old dashboard');
    const bar = screen.getByRole('toolbar');
    expect(within(bar).getByRole('button', { name: 'Refresh' })).toBeInTheDocument();
  });
});

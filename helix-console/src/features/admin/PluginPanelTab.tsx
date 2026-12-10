import type { PluginAdminPanel } from '../../api/plugin-menu';
import { ContentFrame } from '../viewer/ContentFrame';

/**
 * An Administration panel a plugin declares (an "admin.perspective.overlay.*" overlay, as for PUC): the plugin's
 * own page, in the console's content frame. It fills the rest of the window and scrolls inside.
 */
export function PluginPanelTab({ panel }: { panel: PluginAdminPanel }) {
  return (
    <div className="h-[calc(100dvh-200px)] min-h-[420px] overflow-hidden rounded-card">
      <ContentFrame src={panel.url} title={panel.label} />
    </div>
  );
}

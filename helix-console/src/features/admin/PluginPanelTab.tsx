import { useEffect } from 'react';
import type { PluginAdminPanel } from '../../api/plugin-menu';
import { activateAdminPanel, onAdminPanelRegistered } from '../../compat/plugin-state';
import { ContentFrame } from '../viewer/ContentFrame';

/**
 * An Administration panel a plugin declares (an "admin.perspective.overlay.*" overlay, as for PUC): the plugin's
 * own page, in the console's content frame. It fills the rest of the window and scrolls inside. A page that
 * registers itself (mantle_registerSysAdminPanel, CWBA-41 PLG-02) is told when it is shown: activate().
 */
export function PluginPanelTab({ panel }: { panel: PluginAdminPanel }) {
  useEffect(() => {
    // Shown again with the page already registered, or the page registering as it loads.
    activateAdminPanel(panel.id);
    return onAdminPanelRegistered((id) => id === panel.id && activateAdminPanel(id));
  }, [panel.id]);
  return (
    <div className="h-[calc(100dvh-200px)] min-h-[420px] overflow-hidden rounded-card">
      <ContentFrame src={panel.url} title={panel.label} />
    </div>
  );
}

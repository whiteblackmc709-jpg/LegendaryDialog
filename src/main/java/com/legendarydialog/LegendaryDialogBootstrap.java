package com.legendarydialog;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Runs before the registries load. On Paper 1.21.7+ it registers the quick_action / pause_menu dialogs (G key, ESC
 * menu), which Paper only accepts during bootstrap. On older servers it only prepares the default files.
 */
public final class LegendaryDialogBootstrap implements PluginBootstrap {

    @Override
    public void bootstrap(BootstrapContext context) {
        Logger log = Logger.getLogger("LegendaryDialog");
        ClassLoader loader = getClass().getClassLoader();
        try {
            ConfigManager.ensureDefaults(context.getDataDirectory(), loader);
            DialogRouter.bootstrap(context, loader);
        } catch (Throwable t) {   // a bad dialog file must never stop the server from booting
            log.log(Level.SEVERE, "Bootstrap failed (Quick Actions unavailable): " + t, t);
        }
    }
}

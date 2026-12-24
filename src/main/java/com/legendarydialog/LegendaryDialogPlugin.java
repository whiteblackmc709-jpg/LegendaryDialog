package com.legendarydialog;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Map;

/** Composition root and lifecycle. Folia-supported; runs on Paper/Purpur/Folia 1.20.4+ with one jar. */
public final class LegendaryDialogPlugin extends JavaPlugin implements Listener {

    private static LegendaryDialogPlugin instance;
    private Util.Sched sched;
    private Hooks hooks;
    private ConfigManager config;
    private DialogManager manager;
    private DialogRouter router;
    private Commands commands;

    public static LegendaryDialogPlugin get() { return instance; }

    /** Public API: opens a dialog on whichever platform the player uses. Thread-safe. */
    public static void open(Player player, String dialogId) { instance.manager.open(player, dialogId); }

    /** Public API: same, pre-filling inputs, e.g. Map.of("target", "Steve"). */
    public static void open(Player player, String dialogId, Map<String, String> prefill) { instance.manager.open(player, dialogId, prefill); }

    @Override
    public void onEnable() {
        instance = this;
        sched = new Util.Sched(this);
        hooks = new Hooks();
        config = new ConfigManager(this);
        manager = new DialogManager(this);
        hooks.init(this);
        ConfigManager.Result r = config.loadNow();
        config.logProblems(r);
        getLogger().info("Loaded " + r.loaded() + " dialog(s) in " + r.ms() + " ms" + (r.failed() > 0 ? " (" + r.failed() + " failed, see warnings above)" : "") + ".");

        UniversalChestAdapter chest = new UniversalChestAdapter(this);
        // Created only with Floodgate present: the class links against Cumulus.
        router = new DialogRouter(this, chest, hooks.hasFloodgate() ? new BedrockFloodgateAdapter(this) : null);
        getLogger().info("Server " + router.server() + " | native Dialog API: " + (router.nativeUsable() ? "ENABLED"
                : "off -> Java players use the chest-GUI form") + " | Bedrock forms: " + (hooks.hasFloodgate() ? "ON" : "off (no Floodgate)"));

        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().registerEvents(chest, this);
        if (router.nativeAdapter() instanceof Listener l) Bukkit.getPluginManager().registerEvents(l, this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, "BungeeCord");
        commands = new Commands(this);
        onConfigSwapped();
        Bukkit.getOnlinePlayers().forEach(p -> sched.entity(p, () -> manager.loadSettings(p)));   // /reload or late enable
    }

    @Override
    public void onDisable() {
        if (commands != null) commands.unregisterAll();
        if (hooks != null) hooks.shutdown();
        if (sched != null) sched.cancelAll();
        instance = null;
    }

    /** After every config swap (global thread): re-sync commands and check G / ESC registrations. */
    void onConfigSwapped() {
        commands.sync(config.dialogs());
        router.registerQuickActions(config.dialogs());
    }

    @EventHandler public void onJoin(PlayerJoinEvent e) { manager.loadSettings(e.getPlayer()); }
    @EventHandler public void onQuit(PlayerQuitEvent e) { manager.cleanup(e.getPlayer().getUniqueId()); }

    public Util.Sched sched() { return sched; }
    public Hooks hooks() { return hooks; }
    public ConfigManager config() { return config; }
    public DialogManager manager() { return manager; }
    public DialogRouter router() { return router; }

    /** Jar manifest version (getPluginMeta/getDescription are not usable on every server with paper-plugin.yml). */
    public String version() {
        String v = getClass().getPackage().getImplementationVersion();
        return v == null ? "dev" : v;
    }
}

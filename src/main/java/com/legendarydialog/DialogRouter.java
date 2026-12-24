package com.legendarydialog;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chooses the adapter per player: Bedrock (Floodgate) first, then native (server &gt;= 1.21.7 and client protocol
 * &gt;= 771), then the chest GUI. The native adapter lives in its own module and is loaded by name only when the
 * Dialog API exists, so this class can never cause a NoClassDefFoundError on 1.20.4.
 */
public final class DialogRouter {

    public enum Platform { NATIVE, BEDROCK, LEGACY }

    /** Why a player got a platform; {@code reason} is a suffix of the messages.yml key {@code diag-reason-<reason>}. */
    public record Route(Platform platform, String reason) { }

    /** Comparable Minecraft version ("1.21.7", "1.21.7-R0.1-SNAPSHOT", "26.1"). */
    public record Version(int major, int minor, int patch) implements Comparable<Version> {
        private static final Pattern NUMBERS = Pattern.compile("^\\s*(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?");

        public static Version parse(String raw) {
            Matcher m = NUMBERS.matcher(raw == null ? "" : raw);
            if (!m.find()) return new Version(0, 0, 0);
            return new Version(Integer.parseInt(m.group(1)), m.group(2) == null ? 0 : Integer.parseInt(m.group(2)), m.group(3) == null ? 0 : Integer.parseInt(m.group(3)));
        }

        @Override
        public int compareTo(Version o) {
            return major != o.major ? Integer.compare(major, o.major) : minor != o.minor ? Integer.compare(minor, o.minor) : Integer.compare(patch, o.patch);
        }

        @Override
        public String toString() { return major + "." + minor + "." + patch; }
    }

    private static final String NATIVE = "com.legendarydialog.nativeui.ModernNativeAdapter";
    /** Dialog ids registered for G / ESC at bootstrap (filled by the native module). */
    private static volatile Set<String> registered = Set.of();

    private final LegendaryDialogPlugin plugin;
    private final Version server = Version.parse(Bukkit.getBukkitVersion());   // e.g. "1.21.7-R0.1-SNAPSHOT"
    private final DialogAdapter nativeAdapter;   // null when the server has no Dialog API
    private final DialogAdapter chest, bedrock;  // bedrock is null without Floodgate

    DialogRouter(LegendaryDialogPlugin plugin, DialogAdapter chest, DialogAdapter bedrock) {
        this.plugin = plugin;
        this.chest = chest;
        this.bedrock = bedrock;
        DialogAdapter loaded = null;
        if (nativeClasses(plugin.getClass().getClassLoader())) {
            try {
                loaded = (DialogAdapter) Class.forName(NATIVE, true, plugin.getClass().getClassLoader()).getConstructor(LegendaryDialogPlugin.class).newInstance(plugin);
            } catch (ReflectiveOperationException | LinkageError e) {
                plugin.getLogger().log(Level.WARNING, "Native dialog module could not be loaded, using chest/Bedrock forms only: " + e, e);
            }
        }
        this.nativeAdapter = loaded;
    }

    static boolean nativeClasses(ClassLoader loader) {
        try {
            Class.forName("io.papermc.paper.dialog.Dialog", false, loader);
            Class.forName("io.papermc.paper.event.player.PlayerCustomClickEvent", false, loader);
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    /** From the bootstrapper (no server yet): registers the G / ESC dialogs when the Dialog API exists. */
    static void bootstrap(BootstrapContext context, ClassLoader loader) throws ReflectiveOperationException {
        if (nativeClasses(loader)) Class.forName(NATIVE, true, loader).getMethod("install", BootstrapContext.class).invoke(null, context);
    }

    public static void setRegistered(Set<String> ids) { registered = Set.copyOf(ids); }
    public static Set<String> registered() { return registered; }

    public Version server() { return server; }
    public DialogAdapter nativeAdapter() { return nativeAdapter; }

    /** Server new enough (config: fallback.native-min-server) and the native module loaded. */
    public boolean nativeUsable() {
        return nativeAdapter != null && server.compareTo(Version.parse(plugin.config().settings().nativeMinServer())) >= 0;
    }

    public Platform route(Player p) { return explain(p).platform(); }

    /** The single routing decision, with its reason (also used by /legendarydialog diag). */
    public Route explain(Player p) {
        ConfigManager.Settings s = plugin.config().settings();
        if (bedrock != null && plugin.hooks().bedrock(p.getUniqueId())) return s.bedrock() ? new Route(Platform.BEDROCK, "bedrock") : new Route(Platform.LEGACY, "bedrock-disabled");
        if (nativeAdapter == null) return new Route(Platform.LEGACY, "no-native-api");
        if (!nativeUsable()) return new Route(Platform.LEGACY, "server-old");
        int protocol = plugin.hooks().protocol(p.getUniqueId());   // -1 without ViaVersion: client = server version
        return protocol == -1 || protocol >= s.nativeMinProtocol() ? new Route(Platform.NATIVE, "native") : new Route(Platform.LEGACY, "client-old");
    }

    public DialogAdapter adapterFor(Player p) {
        return switch (route(p)) {
            case NATIVE -> nativeAdapter;
            case BEDROCK -> bedrock;
            case LEGACY -> chest;
        };
    }

    public void registerQuickActions(Collection<DialogConfig> configs) {
        if (nativeAdapter != null) nativeAdapter.registerQuickActions(configs);
    }

    public void cleanup(UUID id) {
        chest.cleanup(id);
        if (nativeAdapter != null) nativeAdapter.cleanup(id);
    }
}

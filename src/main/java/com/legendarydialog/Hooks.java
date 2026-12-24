package com.legendarydialog;

import me.clip.placeholderapi.PlaceholderAPI;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.node.Node;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.geysermc.cumulus.form.Form;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * Soft-depends. Each integration is a nested class that is only instantiated when its plugin is enabled, so a
 * missing plugin can never cause NoClassDefFoundError. All accessors are null-safe.
 */
public final class Hooks {

    private Papi papi;
    private Vault vault;
    private Floodgate floodgate;
    private Via via;
    private LuckPerms luckPerms;

    void init(LegendaryDialogPlugin pl) {
        papi = load(pl, "PlaceholderAPI", () -> new Papi(pl));
        vault = load(pl, "Vault", Vault::new);
        floodgate = load(pl, "floodgate", Floodgate::new);
        via = load(pl, "ViaVersion", Via::new);
        luckPerms = load(pl, "LuckPerms", LuckPerms::new);
        pl.getLogger().info("Hooks: PlaceholderAPI=" + (papi != null) + ", Vault=" + (vault != null) + ", Floodgate=" + (floodgate != null)
                + ", ViaVersion=" + (via != null) + ", LuckPerms=" + (luckPerms != null));
        if (Bukkit.getPluginManager().isPluginEnabled("Geyser-Spigot") && floodgate == null) {
            pl.getLogger().warning("Geyser without Floodgate: Bedrock players cannot be detected and get the chest GUI. Install Floodgate for native Bedrock forms.");
        }
    }

    private static <T> T load(LegendaryDialogPlugin pl, String plugin, Supplier<T> factory) {
        if (!Bukkit.getPluginManager().isPluginEnabled(plugin)) return null;
        try {
            return factory.get();
        } catch (Throwable t) {
            pl.getLogger().log(Level.WARNING, "Could not hook into " + plugin + ": " + t, t);
            return null;
        }
    }

    void shutdown() {
        if (papi != null) papi.unregister();
    }

    public boolean hasFloodgate() { return floodgate != null; }
    public boolean hasEconomy() { return vault != null && vault.available(); }
    public boolean bedrock(UUID id) { return floodgate != null && floodgate.isBedrock(id); }
    /** Client protocol via ViaVersion, -1 when unknown. */
    public int protocol(UUID id) { return via == null ? -1 : via.protocol(id); }
    public String papi(Player p, String s) { return papi == null ? s : papi.parse(p, s); }
    public double balance(OfflinePlayer p) { return hasEconomy() ? vault.balance(p) : 0; }
    public boolean withdraw(OfflinePlayer p, double amount) { return hasEconomy() && vault.withdraw(p, amount); }
    public boolean deposit(OfflinePlayer p, double amount) { return hasEconomy() && vault.deposit(p, amount); }
    /** The form is an Object so the outer class never links to Cumulus when Floodgate is absent. */
    public boolean sendForm(UUID id, Object form) { return floodgate != null && floodgate.send(id, form); }

    /** @return false when LuckPerms is not installed. */
    public boolean setPermission(UUID id, String permission, boolean value) {
        if (luckPerms == null) return false;
        luckPerms.set(id, permission, value);
        return true;
    }

    private static final class Papi {
        final PlaceholderExpansion expansion;

        Papi(LegendaryDialogPlugin pl) {
            expansion = new PlaceholderExpansion() {
                @Override public String getIdentifier() { return "legendarydialog"; }
                @Override public String getAuthor() { return "LegendaryDialog"; }
                @Override public String getVersion() { return pl.version(); }
                @Override public boolean persist() { return true; }

                @Override
                public String onRequest(OfflinePlayer player, String params) {   // cache-backed: safe on any thread
                    if (params.equalsIgnoreCase("dialogs_loaded")) return String.valueOf(pl.config().dialogs().size());
                    if (player != null && params.regionMatches(true, 0, "setting_", 0, 8)) return String.valueOf(pl.manager().setting(player.getUniqueId(), params.substring(8)));
                    return null;
                }
            };
            expansion.register();
        }

        String parse(Player p, String s) { return PlaceholderAPI.setPlaceholders(p, s); }
        void unregister() { expansion.unregister(); }
    }

    /** The economy provider is looked up on every call so late-registering economy plugins work. */
    private static final class Vault {
        private Economy economy() {
            RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
            return rsp == null ? null : rsp.getProvider();
        }

        boolean available() { return economy() != null; }
        double balance(OfflinePlayer p) { return economy().getBalance(p); }
        boolean withdraw(OfflinePlayer p, double a) { return economy().withdrawPlayer(p, a).transactionSuccess(); }
        boolean deposit(OfflinePlayer p, double a) { return economy().depositPlayer(p, a).transactionSuccess(); }
    }

    private static final class Floodgate {
        boolean isBedrock(UUID id) { return FloodgateApi.getInstance().isFloodgatePlayer(id); }
        boolean send(UUID id, Object form) { return FloodgateApi.getInstance().sendForm(id, (Form) form); }
    }

    private static final class Via {
        int protocol(UUID id) {
            try { return com.viaversion.viaversion.api.Via.getAPI().getPlayerVersion(id); } catch (Throwable t) { return -1; }
        }
    }

    private static final class LuckPerms {
        void set(UUID id, String permission, boolean value) {
            LuckPermsProvider.get().getUserManager().modifyUser(id, user -> {
                user.data().clear(n -> n.getKey().equals(permission) && n.getContexts().isEmpty());
                user.data().add(Node.builder(permission).value(value).build());
            });
        }
    }
}

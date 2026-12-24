package com.legendarydialog;

import com.destroystokyo.paper.profile.ProfileProperty;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandMap;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Text, sound, item and scheduling helpers shared by every module. Cross-version safe (1.20.4 - 1.21.x). */
public final class Util {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection(); // downsamples hex for Bedrock
    public static final String NAMESPACE = "legendarydialog";

    private Util() { }

    // ---- text
    public static Component mm(String s) { return s == null || s.isEmpty() ? Component.empty() : MM.deserialize(s); }
    public static String esc(String s) { return MM.escapeTags(s == null ? "" : s); }
    public static String plain(String miniMessage) { return PlainTextComponentSerializer.plainText().serialize(mm(miniMessage)); }
    public static String legacy(Component c) { return LEGACY.serialize(c); }
    public static Component noItalic(Component c) { return c.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE); }

    /** Server#getCommandMap is missing on some API versions, CraftServer has it everywhere. */
    public static CommandMap commandMap() {
        try {
            return (CommandMap) Bukkit.getServer().getClass().getMethod("getCommandMap").invoke(Bukkit.getServer());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot access the server CommandMap", e);
        }
    }

    // ---- sound: "key;volume;pitch", or the aliases click / error / success, or an enum-style name (UI_BUTTON_CLICK)
    public static void sound(Player p, ConfigManager.Settings s, String spec) {
        String resolved = switch (spec.strip().toLowerCase(Locale.ROOT)) {
            case "click" -> s.clickSound();
            case "error" -> s.errorSound();
            case "success" -> s.successSound();
            default -> spec;
        };
        String[] a = resolved.split(";");
        try {
            Key key = soundKey(a[0].strip());
            if (key != null) p.playSound(Sound.sound(key, Sound.Source.MASTER,
                    a.length > 1 ? Float.parseFloat(a[1].strip()) : 1f, a.length > 2 ? Float.parseFloat(a[2].strip()) : 1f));
        } catch (RuntimeException ignored) {
            // a bad sound in a config must never break a click; unknown keys are simply silent
        }
    }

    private static Key soundKey(String name) {
        if (name.equals(name.toUpperCase(Locale.ROOT)) && name.contains("_") && !name.contains(".") && !name.contains(":")) {
            try { // org.bukkit.Sound is an enum on 1.20.4 and an interface on 1.21.3+: never reference it directly
                Object sound = Class.forName("org.bukkit.Sound").getField(name).get(null);
                if (sound.getClass().getMethod("getKey").invoke(sound) instanceof NamespacedKey k) return Key.key(k.getNamespace(), k.getKey());
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // unknown constant on this version: fall through to the plain key
            }
        }
        return name.isEmpty() ? null : Key.key(name.toLowerCase(Locale.ROOT));
    }

    // ---- items
    /** Unknown / newer materials fall back instead of crashing; item_model (1.21.4+) is applied only if it exists. */
    @SuppressWarnings("deprecation")
    public static ItemStack item(String material, Material fallback, Component name, List<Component> lore, Integer cmd, String model) {
        Material m = null;
        try { m = material == null || material.isBlank() ? null : Material.matchMaterial(material.strip()); } catch (RuntimeException ignored) { }
        ItemStack stack = new ItemStack(m == null || m.isAir() || !m.isItem() ? fallback : m);
        ItemMeta meta = stack.getItemMeta();
        if (name != null) meta.displayName(name);
        if (lore != null && !lore.isEmpty()) meta.lore(lore);
        try {
            if (cmd != null) meta.setCustomModelData(cmd);
            NamespacedKey key = model == null || model.isBlank() ? null : NamespacedKey.fromString(model.strip().toLowerCase());
            if (key != null) ItemMeta.class.getMethod("setItemModel", NamespacedKey.class).invoke(meta, key);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // not available on this server version: the plain item is fine
        }
        stack.setItemMeta(meta);
        return stack;
    }

    /** Player head from an online owner or a base64 "textures" value. */
    public static ItemStack skull(ItemStack item, OfflinePlayer owner, String texture) {
        if (!(item.getItemMeta() instanceof SkullMeta sm)) return item;
        if (texture != null && !texture.isBlank()) {
            var profile = Bukkit.createProfile(UUID.nameUUIDFromBytes(texture.getBytes()), "legendary");
            profile.setProperty(new ProfileProperty("textures", texture));
            sm.setPlayerProfile(profile);
        } else if (owner != null) sm.setOwningPlayer(owner);
        item.setItemMeta(sm);
        return item;
    }

    /** Paper/Purpur use the main-thread scheduler, Folia the region/entity/async ones (detected by reflection). */
    public static final class Sched {
        private final Plugin plugin;
        private final boolean folia;

        public Sched(Plugin plugin) {
            this.plugin = plugin;
            boolean f;
            try { Class.forName("io.papermc.paper.threadedregions.RegionizedServer"); f = true; } catch (ClassNotFoundException e) { f = false; }
            this.folia = f;
        }

        private static boolean alive(Entity e) { return e instanceof Player p ? p.isOnline() : e.isValid(); }

        /** On the thread owning the entity, next tick; skipped if the entity is gone. */
        public void entity(Entity e, Runnable r) { entityDelayed(e, 1, r); }

        public void entityDelayed(Entity e, long ticks, Runnable r) {
            long delay = Math.max(1, ticks);
            if (folia) e.getScheduler().runDelayed(plugin, t -> r.run(), null, delay);
            else Bukkit.getScheduler().runTaskLater(plugin, () -> { if (alive(e)) r.run(); }, delay);
        }

        public void global(Runnable r) {
            if (folia) Bukkit.getGlobalRegionScheduler().run(plugin, t -> r.run());
            else Bukkit.getScheduler().runTask(plugin, r);
        }

        public void async(Runnable r) {
            if (folia) Bukkit.getAsyncScheduler().runNow(plugin, t -> r.run());
            else Bukkit.getScheduler().runTaskAsynchronously(plugin, r);
        }

        public void cancelAll() {
            if (folia) { Bukkit.getAsyncScheduler().cancelTasks(plugin); Bukkit.getGlobalRegionScheduler().cancelTasks(plugin); }
            else Bukkit.getScheduler().cancelTasks(plugin);
        }
    }
}

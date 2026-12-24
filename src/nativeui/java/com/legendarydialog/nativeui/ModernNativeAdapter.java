package com.legendarydialog.nativeui;

import com.legendarydialog.*;
import com.legendarydialog.DialogConfig.*;
import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.TypedKey;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import io.papermc.paper.registry.event.RegistryEvents;
import io.papermc.paper.registry.set.RegistrySet;
import io.papermc.paper.registry.tag.TagKey;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.logging.Logger;

/**
 * Mojang-native dialogs (Paper 1.21.7+, client 1.21.6+). Loaded by reflection only when the Dialog API exists.
 * Every button points at the server through the custom click key {@code legendarydialog:b/<dialog>/<button>}, so
 * registry (G / ESC) dialogs and inline dialogs behave identically. The rendering functions are static and accept a
 * null player: that is the static copy used for the registry, where no per-player data exists.
 */
public final class ModernNativeAdapter implements DialogAdapter, Listener {

    private static final Logger LOG = Logger.getLogger("LegendaryDialog");
    private static final TagKey<Dialog> QUICK_ACTIONS = TagKey.create(RegistryKey.DIALOG, Key.key("minecraft", "quick_actions"));
    private static final TagKey<Dialog> PAUSE_SCREEN = TagKey.create(RegistryKey.DIALOG, Key.key("minecraft", "pause_screen_additions"));

    /** {t:key} resolver for the player-less registry copy (G / ESC / hub targets); set during bootstrap. */
    private static volatile UnaryOperator<String> bootText = UnaryOperator.identity();

    private final LegendaryDialogPlugin plugin;
    private final InGameEditor editor;

    public ModernNativeAdapter(LegendaryDialogPlugin plugin) {
        this.plugin = plugin;
        this.editor = new InGameEditor(plugin);
    }

    // ================================================================ DialogAdapter

    @Override public void openDialog(Player p, DialogConfig cfg, Map<String, String> values, Component error) { p.showDialog(build(cfg, p, values, error)); }
    @Override public void closeDialog(Player p) {
        try {
            // Adventure added Audience#closeDialog after Paper 1.21.7. Invoke it when available so newer
            // servers preserve the previous screen; on 1.21.7 fall back to Bukkit's compatible closeInventory().
            Class<?> audience = Class.forName("net.kyori.adventure.audience.Audience", false, p.getClass().getClassLoader());
            audience.getMethod("closeDialog").invoke(p);
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            p.closeInventory();
        }
    }
    @Override public boolean supportsNativeDialog() { return true; }
    @Override public void cleanup(UUID id) { editor.cleanup(id); }
    @Override public boolean edit(Player p, String dialogId) { editor.open(p, dialogId); return true; }

    /** Registry entries (G, ESC, registry: true, hub targets) can only be added at bootstrap: tell the admin when a reload changed the set. */
    @Override
    public void registerQuickActions(Collection<DialogConfig> configs) {
        Set<String> registered = DialogRouter.registered(), present = new HashSet<>();
        for (DialogConfig cfg : configs) present.add(cfg.id());
        for (String id : registryIds(configs)) {
            if (!registered.contains(id)) {
                plugin.getLogger().warning("Dialog '" + id + "' must be in the dialog registry (quick_action / pause_menu / registry: true, or listed by a dialog_list hub) but was not registered at startup. Vanilla only accepts this during bootstrap: restart the server.");
            }
        }
        for (String id : registered) {
            if (!present.contains(id)) plugin.getLogger().warning("Dialog '" + id + "' is registered at startup but its file is gone or broken. Its entry keeps working until restart; clicks do nothing.");
        }
    }

    /** Ids that must exist in the registry: G / ESC / {@code registry: true} dialogs and every existing dialog a hub lists. */
    static Set<String> registryIds(Collection<DialogConfig> configs) {
        Set<String> present = new HashSet<>(), ids = new LinkedHashSet<>();
        for (DialogConfig c : configs) present.add(c.id());
        for (DialogConfig c : configs) {
            if (c.registered()) ids.add(c.id());
            if (c.type() == Type.DIALOG_LIST) for (String t : c.dialogs()) if (present.contains(t)) ids.add(t);
        }
        return ids;
    }

    @EventHandler
    public void onCustomClick(PlayerCustomClickEvent event) {
        Key id = event.getIdentifier();
        if (!Util.NAMESPACE.equals(id.namespace()) || !(event.getCommonConnection() instanceof PlayerGameConnection game)) return;
        Player p = game.getPlayer();
        DialogResponseView view = event.getDialogResponseView();
        String value = id.value();
        if (value.startsWith("e/")) { editor.handle(p, value.substring(2), view); return; }
        String[] parts = value.startsWith("b/") ? value.substring(2).split("/", 2) : new String[0];
        DialogConfig cfg = parts.length == 2 ? plugin.config().dialog(parts[0]) : null;
        if (cfg == null) return;   // not ours, or the dialog was removed by a reload while open
        Map<String, String> inputs = new HashMap<>();   // read NOW: the response belongs to this event
        if (view != null) for (Input in : cfg.inputs()) {
            switch (in) {
                case Toggle t -> inputs.put(t.key(), String.valueOf(Boolean.TRUE.equals(view.getBoolean(t.key()))));
                case Slider s -> { Float f = view.getFloat(s.key()); inputs.put(s.key(), f == null ? "" : f == Math.rint(f) ? String.valueOf(f.longValue()) : String.valueOf(f)); }
                default -> { String v = view.getText(in.key()); inputs.put(in.key(), v == null ? "" : v); }
            }
        }
        plugin.sched().entity(p, () -> plugin.manager().submit(p, cfg, parts[1], inputs));
    }

    // ================================================================ rendering (static: player may be null)

    static Dialog build(DialogConfig cfg, Player p, Map<String, String> values, Component error) {
        return Dialog.create(b -> b.empty().base(base(cfg, p, values, error, false)).type(type(cfg, p, values, false)));
    }

    /** Editor preview: looks exactly like the real dialog but every button only returns to the editor (no action ever runs). */
    static Dialog preview(DialogConfig cfg, Player p, Map<String, String> values) {
        return Dialog.create(b -> b.empty().base(base(cfg, p, values, null, true)).type(type(cfg, p, values, true)));
    }

    static DialogBase base(DialogConfig cfg, Player p, Map<String, String> values, Component error, boolean preview) {
        Component title = text(cfg.title(), p, values);
        DialogBase.DialogAfterAction after = preview ? DialogBase.DialogAfterAction.CLOSE : DialogBase.DialogAfterAction.valueOf(cfg.after().name());
        return DialogBase.builder(title).externalTitle(cfg.externalTitle() == null ? title : text(cfg.externalTitle(), p, values))
                .canCloseWithEscape(preview || cfg.escape()).pause(cfg.pause()).afterAction(after)
                .body(body(cfg, p, values, error)).inputs(inputs(cfg, p, values)).build();
    }

    static DialogType type(DialogConfig cfg, Player p, Map<String, String> values, boolean preview) {
        ActionButton exit = cfg.exit() == null ? null : button(cfg, cfg.exit(), p, values, preview);
        if (cfg.type() == Type.SERVER_LINKS) return serverLinks(cfg, exit);
        if (cfg.type() == Type.DIALOG_LIST && !preview) {
            DialogType hub = hub(cfg, exit);
            if (hub != null) return hub;   // otherwise: the generated buttons below behave the same, one server round-trip slower
        }
        List<ActionButton> actions = new ArrayList<>();
        for (Button b : cfg.buttons()) {
            ActionButton ab = button(cfg, b, p, values, preview);
            if (ab != null) actions.add(ab);
        }
        if (actions.isEmpty()) return exit != null ? DialogType.notice(exit) : DialogType.notice();
        return switch (cfg.type()) {
            case NOTICE -> DialogType.notice(actions.get(0));
            case CONFIRMATION -> actions.size() >= 2 ? DialogType.confirmation(actions.get(0), actions.get(1)) : DialogType.notice(actions.get(0));
            case MULTI_ACTION, DIALOG_LIST, SERVER_LINKS -> DialogType.multiAction(actions).exitAction(exit).columns(cfg.columns()).build();
        };
    }

    /** Native DialogListType: the client opens the listed registry dialogs itself. Null when they are not all registered. */
    private static DialogType hub(DialogConfig cfg, ActionButton exit) {
        Set<String> registered = DialogRouter.registered();
        List<TypedKey<Dialog>> keys = new ArrayList<>();
        for (Button b : cfg.buttons()) {   // one generated button per existing listed dialog
            if (!registered.contains(b.id())) return null;
            keys.add(key(b.id()));
        }
        if (keys.isEmpty()) return null;
        try {
            return DialogType.dialogList(RegistrySet.keySet(RegistryKey.DIALOG, keys)).exitAction(exit).columns(cfg.columns()).buttonWidth(cfg.buttonWidth()).build();
        } catch (RuntimeException | LinkageError e) {
            LOG.warning("dialog_list is not supported by this server version, '" + cfg.id() + "' uses plain buttons instead: " + e);
            return null;
        }
    }

    private static DialogType serverLinks(DialogConfig cfg, ActionButton exit) {
        try {
            return DialogType.serverLinks(exit, cfg.columns(), cfg.buttonWidth());
        } catch (RuntimeException | LinkageError e) {
            LOG.warning("server_links is not supported by this server version, '" + cfg.id() + "' shows only its exit button: " + e);
            return exit != null ? DialogType.notice(exit) : DialogType.notice();
        }
    }

    /** The registry copy has no player, so it uses static_body, or drops lines that contain %placeholders%. */
    private static List<DialogBody> body(DialogConfig cfg, Player p, Map<String, String> values, Component error) {
        List<DialogBody> out = new ArrayList<>();
        if (error != null) out.add(DialogBody.plainMessage(error, 320));
        List<Part> parts = p != null ? cfg.body() : !cfg.staticBody().isEmpty() ? cfg.staticBody()
                : cfg.body().stream().filter(x -> !(x instanceof Msg m && m.text().contains("%"))).toList();
        for (Part part : parts) {
            if (part instanceof Msg m) out.add(DialogBody.plainMessage(text(m.text(), p, values), m.width()));
            else if (part instanceof Item i && p != null) {   // items need the live server registries
                ItemStack stack = Util.item(i.material(), Material.STONE, null, null, i.cmd(), null);
                String owner = i.skull() == null ? null : LegendaryDialogPlugin.get().manager().fmt(p, i.skull(), values).strip();
                Player online = owner == null ? null : owner.equalsIgnoreCase("self") ? p : Bukkit.getPlayerExact(owner);   // never a blocking profile lookup
                stack = Util.skull(stack, online, i.texture());
                out.add(DialogBody.item(stack).description(i.desc().isBlank() ? null : DialogBody.plainMessage(text(i.desc(), p, values), 220))
                        .showDecorations(i.decorations()).showTooltip(i.tooltip()).width(i.width()).height(i.height()).build());
            }
        }
        return out;
    }

    private static List<DialogInput> inputs(DialogConfig cfg, Player p, Map<String, String> values) {
        List<DialogInput> out = new ArrayList<>();
        for (Input in : cfg.inputs()) {
            Component label = text(in.label() + (in instanceof Text t && !t.hint().isBlank() ? " <#4A5568>▸ <#8892B0>" + t.hint() : ""), p, values);
            String v = values.get(in.key());   // null in the static copy: fall back to the config's initial value
            out.add(switch (in) {
                case Text t -> DialogInput.text(t.key(), label).width(t.width()).labelVisible(t.labelVisible()).initial(v != null ? v : t.initial())
                        .maxLength(t.max()).multiline(t.multiline() ? TextDialogInput.MultilineOptions.create(t.maxLines(), t.height()) : null).build();
                case Slider s -> {
                    float f = s.initial();
                    try { if (v != null) f = Float.parseFloat(v); } catch (NumberFormatException ignored) { }
                    yield DialogInput.numberRange(s.key(), label, s.min(), s.max()).width(s.width()).labelFormat(s.format())
                            .initial(Math.max(s.min(), Math.min(s.max(), f))).step(s.step()).build();
                }
                case Toggle t -> DialogInput.bool(t.key(), label).initial(Boolean.parseBoolean(v != null ? v : t.initial())).onTrue(t.onTrue()).onFalse(t.onFalse()).build();
                case Drop d -> {
                    String sel = v != null ? v : d.initial();
                    List<SingleOptionDialogInput.OptionEntry> entries = new ArrayList<>();
                    boolean found = d.options().stream().anyMatch(o -> o.id().equals(sel));
                    for (Opt o : d.options()) {
                        entries.add(SingleOptionDialogInput.OptionEntry.create(o.id(), text(o.display(), p, values), found ? o.id().equals(sel) : entries.isEmpty()));
                    }
                    yield DialogInput.singleOption(d.key(), label, entries).width(d.width()).labelVisible(true).build();
                }
            });
        }
        return out;
    }

    /** @return null when a HIDE view requirement fails. LOCK shows a struck-through button with the reason as tooltip. */
    private static ActionButton button(DialogConfig cfg, Button b, Player p, Map<String, String> values, boolean preview) {
        boolean locked = false;
        Component label = text(b.label(), p, values), tooltip = b.tooltip().isBlank() ? null : text(b.tooltip(), p, values);
        if (p != null && !LegendaryDialogPlugin.get().manager().test(p, b.view(), values)) {
            if (!b.view().lock()) return null;
            locked = true;
            label = Component.empty().color(NamedTextColor.DARK_GRAY).decorate(TextDecoration.STRIKETHROUGH).append(label);
            tooltip = text(b.view().deny().isBlank() ? LegendaryDialogPlugin.get().config().raw(p, "requirement-failed") : b.view().deny(), p, values).colorIfAbsent(NamedTextColor.RED);
        }
        DialogAction action = null;
        if (preview) action = DialogAction.customClick(Key.key(Util.NAMESPACE, "e/preview_end"), null);
        else if (!locked) {
            // Client-side actions: no server round-trip. command_template runs WITHOUT server validation or requirements.
            if (!b.url().isBlank()) action = DialogAction.staticAction(ClickEvent.openUrl(b.url()));
            else if (!b.copy().isBlank()) action = DialogAction.staticAction(ClickEvent.copyToClipboard(b.copy()));
            else if (!b.command().isBlank()) action = DialogAction.commandTemplate(b.command());
        }
        if (action == null) action = DialogAction.customClick(Key.key(Util.NAMESPACE, "b/" + cfg.id() + "/" + b.id()), null);
        return ActionButton.builder(label).tooltip(tooltip).width(b.width()).action(action).build();
    }

    private static Component text(String raw, Player p, Map<String, String> values) {
        return p == null ? Util.mm(bootText.apply(raw)) : LegendaryDialogPlugin.get().manager().comp(p, raw, values);
    }

    // ================================================================ Quick Actions (G) and Pause Menu (ESC)

    /** Bootstrap only (reflection from DialogRouter). Static launchers: clicks still run the full server pipeline. */
    public static void install(BootstrapContext context) {
        List<String> problems = new ArrayList<>();
        Map<String, DialogConfig> all = ConfigManager.loadDialogs(context.getDataDirectory().resolve("dialogs"), problems, new int[1]);
        Set<String> ids = registryIds(all.values());
        List<DialogConfig> toRegister = new ArrayList<>();
        for (DialogConfig cfg : all.values()) if (ids.contains(cfg.id())) toRegister.add(cfg);
        problems.forEach(LOG::warning);
        if (toRegister.isEmpty()) return;
        bootText = ConfigManager.bootTranslator(context.getDataDirectory());
        DialogRouter.setRegistered(new HashSet<>(toRegister.stream().map(DialogConfig::id).toList()));   // before the handler: hubs read it

        context.getLifecycleManager().registerEventHandler(RegistryEvents.DIALOG.compose().newHandler(event -> {
            for (DialogConfig cfg : toRegister) {
                try {
                    DialogBase base = base(cfg, null, Map.of(), null, false);
                    DialogType type = type(cfg, null, Map.of(), false);
                    event.registry().register(key(cfg.id()), b -> b.base(base).type(type));
                } catch (RuntimeException e) {
                    LOG.severe("Could not register '" + cfg.id() + "' in the dialog registry: " + e);
                }
            }
        }));
        context.getLifecycleManager().registerEventHandler(LifecycleEvents.TAGS.postFlatten(RegistryKey.DIALOG), event -> {
            List<TypedKey<Dialog>> quick = toRegister.stream().filter(DialogConfig::quick).map(c -> key(c.id())).toList();
            List<TypedKey<Dialog>> pause = toRegister.stream().filter(DialogConfig::pauseMenu).map(c -> key(c.id())).toList();
            if (!quick.isEmpty()) event.registrar().addToTag(QUICK_ACTIONS, quick);
            if (!pause.isEmpty()) event.registrar().addToTag(PAUSE_SCREEN, pause);
        });
        LOG.info("Registered " + toRegister.size() + " dialog(s) in the dialog registry (Quick Actions G / Pause Menu ESC / hubs).");
    }

    private static TypedKey<Dialog> key(String id) {
        return TypedKey.create(RegistryKey.DIALOG, Key.key(Util.NAMESPACE, id));
    }
}

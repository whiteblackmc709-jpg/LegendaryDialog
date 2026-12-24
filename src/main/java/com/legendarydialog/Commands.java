package com.legendarydialog;

import com.legendarydialog.DialogConfig.*;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** /legendarydialog admin command, plus the per-dialog commands (/menu, /pay...) registered straight into the CommandMap. */
final class Commands {

    private final LegendaryDialogPlugin plugin;
    private final Map<String, Command> dynamic = new HashMap<>();

    Commands(LegendaryDialogPlugin plugin) {
        this.plugin = plugin;
        Util.commandMap().register("legendarydialog", new Admin());
    }

    /** Global thread / startup. Removes the previous set, then registers every dialog's `commands:`. */
    synchronized void sync(Collection<DialogConfig> dialogs) {
        unregisterAll();
        CommandMap map = Util.commandMap();
        Map<String, Command> known = map.getKnownCommands();
        for (DialogConfig cfg : dialogs) for (String label : cfg.commands()) {
            Command existing = known.get(label);
            if (dynamic.containsKey(label)) { plugin.getLogger().warning("Dialog '" + cfg.id() + "': /" + label + " is already used by another dialog, skipped."); continue; }
            if (existing != null) {
                if (!plugin.config().settings().overrideCommands()) {
                    plugin.getLogger().warning("Dialog '" + cfg.id() + "': /" + label + " belongs to another plugin. Set commands.override-existing: true in config.yml to replace it.");
                    continue;
                }
                known.values().removeIf(c -> c == existing);
            }
            Command c = new Dynamic(label, cfg.id());
            map.register("legendarydialog", c);
            dynamic.put(label, c);
        }
        Bukkit.getOnlinePlayers().forEach(p -> plugin.sched().entity(p, p::updateCommands));
    }

    synchronized void unregisterAll() {
        Map<String, Command> known = Util.commandMap().getKnownCommands();
        dynamic.values().forEach(c -> { c.unregister(Util.commandMap()); known.values().removeIf(x -> x == c); });
        dynamic.clear();
    }

    /** /menu, /pay... : looked up at execution time so reloads never leave a stale dialog. Arguments pre-fill the inputs. */
    private final class Dynamic extends Command {
        private final String dialogId;

        Dynamic(String label, String dialogId) {
            super(label, "Opens the " + dialogId + " dialog", "/" + label, List.of());
            this.dialogId = dialogId;
        }

        @Override
        public boolean execute(@NotNull CommandSender sender, @NotNull String label, @NotNull String[] args) {
            DialogConfig cfg = plugin.config().dialog(dialogId);
            if (!(sender instanceof Player p)) plugin.config().send(sender, "player-only");
            else if (cfg == null) plugin.config().send(p, "dialog-not-found", "id", dialogId);
            else if (!cfg.permission().isBlank() && !p.hasPermission(cfg.permission())) plugin.config().send(p, "no-permission");
            else {
                Map<String, String> prefill = new HashMap<>();
                for (int i = 0; i < args.length && i < cfg.inputs().size(); i++) prefill.put(cfg.inputs().get(i).key(), args[i]);
                plugin.manager().open(p, dialogId, prefill);
            }
            return true;
        }

        @Override
        public @NotNull List<String> tabComplete(@NotNull CommandSender sender, @NotNull String alias, @NotNull String[] args) {
            DialogConfig cfg = plugin.config().dialog(dialogId);
            if (cfg == null || args.length == 0 || args.length > cfg.inputs().size()) return List.of();
            List<String> out = new ArrayList<>();
            Input in = cfg.inputs().get(args.length - 1);
            if (in instanceof Drop d) d.options().forEach(o -> out.add(o.id()));
            else if (in instanceof Toggle) out.addAll(List.of("true", "false"));
            else if (in instanceof Text t && t.check().kind() == Kind.PLAYER) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            return filter(out, args[args.length - 1]);
        }
    }

    private static List<String> filter(List<String> all, String prefix) {
        List<String> out = new ArrayList<>(all);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(prefix.toLowerCase(Locale.ROOT)));
        return out;
    }

    private final class Admin extends Command {
        private static final List<String> SUBS = List.of("help", "reload", "list", "open", "editor", "test", "diag");

        Admin() {
            super("legendarydialog", "LegendaryDialog administration", "/legendarydialog help", List.of("ldialog", "ld"));
        }

        @Override
        public boolean execute(@NotNull CommandSender sender, @NotNull String label, @NotNull String[] args) {
            ConfigManager c = plugin.config();
            if (!sender.hasPermission("legendarydialog.admin")) { c.send(sender, "no-permission"); return true; }
            String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
            Player self = sender instanceof Player p ? p : null;
            switch (sub) {
                case "reload" -> reload(sender);
                case "list" -> {
                    List<DialogConfig> all = c.dialogs().stream().filter(d -> !d.id().equals("legendary_test")).toList();
                    c.send(sender, "list-header", "count", String.valueOf(all.size()));
                    for (DialogConfig d : all) c.send(sender, "list-entry", "id", d.id(),
                            "flags", ((d.quick() ? " G" : "") + (d.pauseMenu() ? " ESC" : "") + (d.commands().isEmpty() ? "" : " /" + String.join(" /", d.commands()))).strip());
                }
                case "open" -> {
                    if (args.length < 2) c.send(sender, "help", "label", "legendarydialog");
                    else if (args.length >= 3 && !sender.hasPermission("legendarydialog.open.others")) c.send(sender, "no-permission");
                    else if (args.length >= 3) {
                        String targetName = args[2], dialogId = args[1].toLowerCase(Locale.ROOT);
                        // Bukkit's online-player lookup is global state on Folia.
                        plugin.sched().global(() -> {
                            Player target = Bukkit.getPlayerExact(targetName);
                            if (target == null) sendToSender(sender, () -> c.send(sender, "player-not-found", "player", targetName));
                            else plugin.manager().open(target, dialogId);
                        });
                    } else if (self == null) c.send(sender, "player-only");
                    else plugin.manager().open(self, args[1].toLowerCase(Locale.ROOT));
                }
                case "editor" -> {
                    if (self == null) c.send(sender, "player-only");
                    else if (!sender.hasPermission("legendarydialog.editor")) c.send(sender, "no-permission");
                    else if (args.length < 2) c.send(sender, "help", "label", "legendarydialog");
                    else if (!plugin.router().nativeUsable()) c.send(sender, "editor-native-only");
                    else plugin.router().nativeAdapter().edit(self, args[1].toLowerCase(Locale.ROOT));
                }
                case "test" -> { if (self != null) plugin.manager().open(self, "legendary_test"); else c.send(sender, "player-only"); }
                case "diag" -> {
                    String targetName = args.length >= 2 ? args[1] : null;
                    if (targetName == null) {
                        if (self == null) c.send(sender, "player-only");
                        else diag(sender, self, self.getName());
                    } else {
                        // Resolve online players on the global scheduler, then inspect on that player's region.
                        plugin.sched().global(() -> {
                            Player target = Bukkit.getPlayerExact(targetName);
                            if (target == null) sendToSender(sender, () -> c.send(sender, "player-not-found", "player", targetName));
                            else diag(sender, target, targetName);
                        });
                    }
                }
                default -> c.send(sender, "help", "label", label);
            }
            return true;
        }

        /**
         * Inspect the target on the target's owning region. Folia does not allow reading another player's state
         * from the command sender's region. Send the result back on the sender's owning region as well.
         */
        private void diag(CommandSender sender, Player target, String targetName) {
            Runnable inspect = () -> {
                if (!target.isOnline()) {
                    sendToSender(sender, () -> plugin.config().send(sender, "player-not-found", "player", targetName));
                    return;
                }

                ConfigManager c = plugin.config();
                DialogRouter router = plugin.router();
                DialogRouter.Route route = router.explain(target);
                String adapter = router.adapterFor(target).getClass().getSimpleName();
                int protocol = plugin.hooks().protocol(target.getUniqueId());
                java.util.Locale locale = ConfigManager.localeOf(target);
                boolean bedrock = plugin.hooks().bedrock(target.getUniqueId());
                String server = router.server().major() + "." + router.server().minor() + "." + router.server().patch();
                Runnable output = () -> c.send(sender, "diag", "player", targetName, "platform", route.platform().name(),
                        "adapter", adapter, "reason_raw", c.raw(sender, "diag-reason-" + route.reason()),
                        "server", server, "protocol", protocol == -1 ? "?" : String.valueOf(protocol),
                        "locale", locale == null ? "?" : locale.toString(), "bedrock", String.valueOf(bedrock));
                sendToSender(sender, output);
            };

            if (sender == target) inspect.run();
            else plugin.sched().entity(target, inspect);
        }

        private void sendToSender(CommandSender sender, Runnable task) {
            if (sender instanceof Player player) plugin.sched().entity(player, task);
            else plugin.sched().global(task);
        }

        private void reload(CommandSender sender) {
            ConfigManager c = plugin.config();
            c.send(sender, "reload-start");
            c.reloadAsync().whenComplete((r, error) -> {
                Runnable report = () -> {
                    if (error != null) { plugin.getLogger().severe("Reload failed: " + error); c.send(sender, "reload-failed", "error", String.valueOf(error.getMessage())); return; }
                    c.logProblems(r);
                    c.send(sender, "reload-done", "count", String.valueOf(r.loaded()), "ms", String.valueOf(r.ms()), "failed", String.valueOf(r.failed()));
                    r.problems().stream().limit(5).forEach(pr -> c.send(sender, "reload-problem", "problem", pr.split("\n")[0]));
                    if (r.problems().size() > 5) c.send(sender, "reload-more-problems", "count", String.valueOf(r.problems().size() - 5));
                };
                if (sender instanceof Player p) plugin.sched().entity(p, report); else report.run();   // players must be messaged from their own thread
            });
        }

        @Override
        public @NotNull List<String> tabComplete(@NotNull CommandSender sender, @NotNull String alias, @NotNull String[] args) {
            if (!sender.hasPermission("legendarydialog.admin")) return List.of();
            List<String> out = new ArrayList<>();
            if (args.length == 1) out.addAll(SUBS);
            else if (args.length == 2 && (args[0].equalsIgnoreCase("open") || args[0].equalsIgnoreCase("editor"))) plugin.config().dialogs().forEach(d -> { if (!d.id().equals("legendary_test")) out.add(d.id()); });
            else if (args.length == 2 && args[0].equalsIgnoreCase("diag")) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            else if (args.length == 3 && args[0].equalsIgnoreCase("open")) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            return filter(out, args.length == 0 ? "" : args[args.length - 1]);
        }
    }
}

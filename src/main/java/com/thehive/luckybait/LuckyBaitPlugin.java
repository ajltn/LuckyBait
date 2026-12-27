package com.thehive.luckybait;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class LuckyBaitPlugin extends JavaPlugin implements Listener {

    private final Map<UUID, Long> lastCast = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Long> activeUntil = new HashMap<>();

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFish(PlayerFishEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();

        if (event.getState() == PlayerFishEvent.State.FISHING || event.getState() == PlayerFishEvent.State.REEL_IN) {
            if (activeUntil.getOrDefault(uuid, 0L) > now) return;

            long cdEnd = cooldowns.getOrDefault(uuid, 0L);
            if (cdEnd > now) {
                long secs = (cdEnd - now) / 1000L;
                player.sendActionBar(Component.text("⏳ Lucky Bait: " + secs + "s", NamedTextColor.RED));
                return;
            }

            long prev = lastCast.getOrDefault(uuid, 0L);
            if (now - prev <= 1000L) {
                lastCast.remove(uuid);
                int lvl = getFishingLevel(player);
                int durationSecs = Math.min(120, 30 + (lvl * 2));

                activeUntil.put(uuid, now + (durationSecs * 1000L));
                cooldowns.put(uuid, now + (300 * 1000L));

                player.sendMessage(Component.text("LUCKY BAIT! ", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(Component.text("Active for " + durationSecs + "s (Lvl " + lvl + ")!", NamedTextColor.YELLOW)));

                Bukkit.getScheduler().runTaskLater(this, () -> {
                    if (activeUntil.getOrDefault(uuid, 0L) <= System.currentTimeMillis()) {
                        activeUntil.remove(uuid);
                        if (player.isOnline()) {
                            player.sendMessage(Component.text("Lucky Bait expired.", NamedTextColor.RED));
                        }
                    }
                }, durationSecs * 20L);
            } else {
                lastCast.put(uuid, now);
                player.sendActionBar(Component.text("✦ LUCKY BAIT READY (Click again)", NamedTextColor.YELLOW, TextDecoration.BOLD));
            }
        } else if (event.getState() == PlayerFishEvent.State.CAUGHT_FISH) {
            if (event.getCaught() instanceof Item caughtItem) {
                boolean isLuckyActive = activeUntil.getOrDefault(uuid, 0L) > now;

                Bukkit.getScheduler().runTask(this, () -> {
                    if (!player.isOnline()) return;

                    ItemStack singleFish = caughtItem.getItemStack().clone();
                    singleFish.setAmount(1);

                    int bonusFish = 0;
                    if (isLuckyActive) {
                        int lvl = getFishingLevel(player);
                        int tripleChance = lvl * 2;
                        bonusFish = ThreadLocalRandom.current().nextInt(100) < tripleChance ? 2 : 1;

                        ItemStack stack = singleFish.clone();
                        stack.setAmount(bonusFish);
                        Map<Integer, ItemStack> leftover = player.getInventory().addItem(stack);
                        leftover.values().forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));

                        if (bonusFish == 2) {
                            player.sendMessage(Component.text("TRIPLE CATCH! ", NamedTextColor.GOLD, TextDecoration.BOLD)
                                    .append(Component.text("+2 bonus fish!", NamedTextColor.YELLOW)));
                        } else {
                            player.sendMessage(Component.text("DOUBLE CATCH! ", NamedTextColor.GREEN, TextDecoration.BOLD)
                                    .append(Component.text("+1 bonus fish!", NamedTextColor.YELLOW)));
                        }
                    }

                    int totalCaught = 1 + bonusFish;
                    creditCompetitionPoints(player, singleFish, totalCaught);
                });
            }
        }
    }

    private void creditCompetitionPoints(Player player, ItemStack fishItem, int totalCaught) {
        try {
            Plugin emfPlugin = Bukkit.getPluginManager().getPlugin("EvenMoreFish");
            if (emfPlugin == null || !emfPlugin.isEnabled()) return;

            Object activeComp = findActiveCompetition(emfPlugin);
            if (activeComp == null) return;

            Method getType = activeComp.getClass().getMethod("getCompetitionType");
            Object compType = getType.invoke(activeComp);
            if (compType == null || !compType.toString().equalsIgnoreCase("MOST_FISH")) return;

            Class<?> fishManagerClass = Class.forName("com.oheers.fish.fishing.items.FishManager");
            Method getInstance = fishManagerClass.getMethod("getInstance");
            Object fishManager = getInstance.invoke(null);

            Method getFish = fishManagerClass.getMethod("getFish", ItemStack.class);
            Object emfFish = getFish.invoke(fishManager, fishItem);
            if (emfFish == null) return;

            int pointsPerFish = getRarityPoints(emfFish);
            int totalPoints = totalCaught * pointsPerFish;
            int extraPointsToAdd = totalPoints - 1;

            if (extraPointsToAdd > 0) {
                Class<?> iFishClass = Class.forName("com.oheers.fish.api.fishing.items.IFish");
                Method applyMethod = activeComp.getClass().getMethod("applyToLeaderboard", iFishClass, Player.class);

                for (int i = 0; i < extraPointsToAdd; i++) {
                    applyMethod.invoke(activeComp, emfFish, player);
                }
                player.sendMessage(Component.text("+" + totalPoints + " Contest Points ", NamedTextColor.AQUA, TextDecoration.BOLD)
                        .append(Component.text("(" + totalCaught + "x × " + pointsPerFish + " pts)", NamedTextColor.GRAY)));
            }
        } catch (Throwable t) {
            getLogger().warning("[Debug] Competition hook error: " + t.toString());
        }
    }

    private Object findActiveCompetition(Plugin emfPlugin) {
        // 1. Check static fields directly on Competition class (e.g. activeCompetition / currentlyActive)
        try {
            Class<?> compClass = Class.forName("com.oheers.fish.competition.Competition");
            for (Field f : compClass.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    f.setAccessible(true);
                    Object val = f.get(null);
                    if (val != null && val.getClass().getName().equals("com.oheers.fish.competition.Competition")) {
                        return val;
                    }
                }
            }
        } catch (Throwable ignored) {}

        // 2. Recursively scan fields on EvenMoreFish plugin instance up to 3 levels deep
        Set<Object> visited = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        return scanForCompetition(emfPlugin, visited, 0);
    }

    private Object scanForCompetition(Object obj, Set<Object> visited, int depth) {
        if (obj == null || depth > 3 || !visited.add(obj)) return null;
        if (obj.getClass().getName().equals("com.oheers.fish.competition.Competition")) return obj;

        Class<?> cls = obj.getClass();
        while (cls != null && cls.getName().startsWith("com.oheers.fish")) {
            for (Field f : cls.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object val = f.get(obj);
                    if (val == null) continue;
                    if (val.getClass().getName().equals("com.oheers.fish.competition.Competition")) return val;
                    if (val.getClass().getName().startsWith("com.oheers.fish")) {
                        Object found = scanForCompetition(val, visited, depth + 1);
                        if (found != null) return found;
                    }
                } catch (Throwable ignored) {}
            }
            cls = cls.getSuperclass();
        }
        return null;
    }

    private int getRarityPoints(Object emfFish) {
        try {
            Method getRarity = emfFish.getClass().getMethod("getRarity");
            Object rarity = getRarity.invoke(emfFish);
            if (rarity == null) return 1;

            Method getId = rarity.getClass().getMethod("getId");
            String id = ((String) getId.invoke(rarity)).toLowerCase();

            return switch (id) {
                case "rare" -> 2;
                case "epic" -> 3;
                case "legendary" -> 5;
                default -> 1;
            };
        } catch (Throwable ignored) {
            return 1;
        }
    }

    private int getFishingLevel(Player player) {
        try {
            if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                                Class<?> papi = Class.forName("me.clip.placeholderapi.PlaceholderAPI");
                Method setPlaceholders = papi.getMethod("setPlaceholders", Player.class, String.class);
                
                                String raw = (String) setPlaceholders.invoke(null, player, "%auraskills_fishing%");
                return Integer.parseInt(raw);
            }
        } catch (Throwable ignored) {}
        return 1;
    }
}


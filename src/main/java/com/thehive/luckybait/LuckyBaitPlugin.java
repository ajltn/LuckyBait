package com.thehive.luckybait;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.lang.reflect.Method;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

public class LuckyBaitPlugin extends JavaPlugin implements Listener {

    private final Map<UUID, Long> lastCast = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Long> activeUntil = new HashMap<>();
    private volatile Object activeCompetition = null;

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskLater(this, this::hookEvenMoreFishEvents, 20L);
    }

    @SuppressWarnings("unchecked")
    private void hookEvenMoreFishEvents() {
        try {
            Plugin emf = Bukkit.getPluginManager().getPlugin("EvenMoreFish");
            if (emf == null) return;

            ClassLoader emfLoader = emf.getClass().getClassLoader();
            File emfJar = new File(emf.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());

            Class<? extends Event> startEventClass = null;
            Class<? extends Event> endEventClass = null;

            try (JarFile jar = new JarFile(emfJar)) {
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    if (name.endsWith("CompetitionStartEvent.class")) {
                        String className = name.replace('/', '.').substring(0, name.length() - 6);
                        startEventClass = (Class<? extends Event>) Class.forName(className, true, emfLoader);
                    } else if (name.endsWith("CompetitionEndEvent.class")) {
                        String className = name.replace('/', '.').substring(0, name.length() - 6);
                        endEventClass = (Class<? extends Event>) Class.forName(className, true, emfLoader);
                    }
                }
            }

            if (startEventClass != null) {
                Bukkit.getPluginManager().registerEvent(startEventClass, this, EventPriority.MONITOR, (listener, event) -> {
                    try {
                        Method getComp = event.getClass().getMethod("getCompetition");
                        activeCompetition = getComp.invoke(event);
                    } catch (Throwable t) {
                        getLogger().warning("[EMF-Hook] Failed to get competition: " + t);
                    }
                }, this);
                getLogger().info("[EMF-Hook] Hooked " + startEventClass.getName() + " successfully!");
            }

            if (endEventClass != null) {
                Bukkit.getPluginManager().registerEvent(endEventClass, this, EventPriority.MONITOR, (listener, event) -> {
                    activeCompetition = null;
                }, this);
            }
        } catch (Throwable t) {
            getLogger().warning("[EMF-Hook] Error hooking EvenMoreFish: " + t);
        }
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
        Object comp = activeCompetition;
        if (comp == null) return;

        try {
            Plugin emf = Bukkit.getPluginManager().getPlugin("EvenMoreFish");
            if (emf == null) return;
            ClassLoader emfLoader = emf.getClass().getClassLoader();

            Method getType = comp.getClass().getMethod("getCompetitionType");
            Object compType = getType.invoke(comp);
            if (compType == null || !compType.toString().equalsIgnoreCase("MOST_FISH")) return;

            Class<?> fishManagerClass = Class.forName("com.oheers.fish.fishing.items.FishManager", true, emfLoader);
            Method getInstance = fishManagerClass.getMethod("getInstance");
            Object fishManager = getInstance.invoke(null);

            Method getFish = fishManagerClass.getMethod("getFish", ItemStack.class);
            Object emfFish = getFish.invoke(fishManager, fishItem);
            if (emfFish == null) return;

            int pointsPerFish = getRarityPoints(emfFish);
            int totalPoints = totalCaught * pointsPerFish;
            int extraPointsToAdd = totalPoints - 1;

            if (extraPointsToAdd > 0) {
                Class<?> iFishClass = Class.forName("com.oheers.fish.api.fishing.items.IFish", true, emfLoader);
                Method applyMethod = comp.getClass().getMethod("applyToLeaderboard", iFishClass, Player.class);

                for (int i = 0; i < extraPointsToAdd; i++) {
                    applyMethod.invoke(comp, emfFish, player);
                }
                player.sendMessage(Component.text("+" + totalPoints + " Contest Points ", NamedTextColor.AQUA, TextDecoration.BOLD)
                        .append(Component.text("(" + totalCaught + "x × " + pointsPerFish + " pts)", NamedTextColor.GRAY)));
            }
        } catch (Throwable t) {
            getLogger().warning("[EMF-Hook] Competition point error: " + t);
        }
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

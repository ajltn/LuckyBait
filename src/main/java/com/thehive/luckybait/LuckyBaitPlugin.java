package com.thehive.luckybait;

import com.oheers.fish.api.EMFCompetitionEndEvent;
import com.oheers.fish.api.EMFCompetitionStartEvent;
import com.oheers.fish.api.fishing.items.IFish;
import com.oheers.fish.competition.Competition;
import com.oheers.fish.competition.types.MostFishCompetitionType;
import com.oheers.fish.fishing.items.FishManager;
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
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class LuckyBaitPlugin extends JavaPlugin implements Listener {

    private final Map<UUID, Long> lastCast = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Long> activeUntil = new HashMap<>();
    private Competition activeCompetition = null;

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCompetitionStart(EMFCompetitionStartEvent event) {
        this.activeCompetition = event.getCompetition();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCompetitionEnd(EMFCompetitionEndEvent event) {
        this.activeCompetition = null;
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
        if (activeCompetition == null) return;
        if (!(activeCompetition.getCompetitionType() instanceof MostFishCompetitionType)) return;

        IFish emfFish = FishManager.getInstance().getFish(fishItem);
        if (emfFish == null) return;

        int pointsPerFish = getRarityPoints(emfFish);
        int totalPoints = totalCaught * pointsPerFish;
        int extraPointsToAdd = totalPoints - 1;

        if (extraPointsToAdd > 0) {
            for (int i = 0; i < extraPointsToAdd; i++) {
                activeCompetition.applyToLeaderboard(emfFish, player);
            }
            player.sendMessage(Component.text("+" + totalPoints + " Contest Points ", NamedTextColor.AQUA, TextDecoration.BOLD)
                    .append(Component.text("(" + totalCaught + "x × " + pointsPerFish + " pts)", NamedTextColor.GRAY)));
        }
    }

    private int getRarityPoints(IFish emfFish) {
        if (emfFish.getRarity() == null) return 1;
        return switch (emfFish.getRarity().getId().toLowerCase()) {
            case "rare" -> 2;
            case "epic" -> 3;
            case "legendary" -> 5;
            default -> 1;
        };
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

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
                player.sendActionBar(Component.text("Lucky Bait Cooldown: " + secs + "s", NamedTextColor.RED));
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
                        .append(Component.text("Active for " + durationSecs + "s (Fishing Lvl " + lvl + ")!", NamedTextColor.YELLOW)));

                Bukkit.getScheduler().runTaskLater(this, () -> {
                    if (activeUntil.getOrDefault(uuid, 0L) <= System.currentTimeMillis()) {
                        activeUntil.remove(uuid);
                        if (player.isOnline()) {
                            player.sendMessage(Component.text("Your Lucky Bait has expired.", NamedTextColor.RED));
                        }
                    }
                }, durationSecs * 20L);
            } else {
                lastCast.put(uuid, now);
                player.sendActionBar(Component.text("** LUCKY BAIT READY ** (Right-click again to activate!)", NamedTextColor.YELLOW, TextDecoration.BOLD));
            }
        } else if (event.getState() == PlayerFishEvent.State.CAUGHT_FISH) {
            if (activeUntil.getOrDefault(uuid, 0L) > now && event.getCaught() instanceof Item caughtItem) {
                // Run 1 tick later so EvenMoreFish has already replaced the vanilla item with the custom EMF fish
                Bukkit.getScheduler().runTask(this, () -> {
                    if (!player.isOnline()) return;

                    ItemStack stack = caughtItem.getItemStack().clone();
                    int lvl = getFishingLevel(player);
                    int tripleChance = lvl * 2;
                    int bonus = ThreadLocalRandom.current().nextInt(100) < tripleChance ? 2 : 1;

                    stack.setAmount(bonus);
                    Map<Integer, ItemStack> leftover = player.getInventory().addItem(stack);
                    leftover.values().forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));

                    if (bonus == 2) {
                        player.sendMessage(Component.text("TRIPLE CATCH! ", NamedTextColor.GOLD, TextDecoration.BOLD)
                                .append(Component.text("+2 bonus fish!", NamedTextColor.YELLOW)));
                    } else {
                        player.sendMessage(Component.text("DOUBLE CATCH! ", NamedTextColor.GREEN, TextDecoration.BOLD)
                                .append(Component.text("+1 bonus fish!", NamedTextColor.YELLOW)));
                    }
                });
            }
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
        } catch (Exception ignored) {}
        return 1;
    }
}

package testylemonad.meteor;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.ShulkerBox;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.Locale;
import java.util.Random;

public class MeteorPlugin extends JavaPlugin {

    private int maxRadius;
    private double startHeight;
    private double speed;
    private boolean consumeItem;
    private String shulkerSource;
    
    private Particle trailParticle;
    private Particle explosionParticle;
    private Sound explosionSound;
    private Sound ambientSound;

    private final Random random = new Random();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadPluginConfig();

        if (getCommand("meteor") != null) {
            getCommand("meteor").setExecutor(this);
        }
        getLogger().info("Плагин meteor от TestyLemonad успешно запущен!");
    }

    private void loadPluginConfig() {
        reloadConfig();
        maxRadius = getConfig().getInt("settings.max-radius", 25);
        startHeight = getConfig().getDouble("settings.start-height", 40.0);
        speed = getConfig().getDouble("settings.speed", 1.5);
        consumeItem = getConfig().getBoolean("settings.consume-item", false);
        
        shulkerSource = getConfig().getString("settings.shulker-source", "HAND").toUpperCase().trim();

        trailParticle = parseParticle(getConfig().getString("effects.trail-particle", "FLAME"), Particle.FLAME);
        explosionParticle = parseParticle(getConfig().getString("effects.explosion-particle", "EXPLOSION"), Particle.EXPLOSION);
        
        explosionSound = parseSound(getConfig().getString("effects.explosion-sound", "ENTITY_GENERIC_EXPLODE"), Sound.ENTITY_GENERIC_EXPLODE);
        ambientSound = parseSound(getConfig().getString("effects.ambient-sound", "ENTITY_GHAST_SHOOT"), Sound.ENTITY_GHAST_SHOOT);
    }

    private Particle parseParticle(String input, Particle def) {
        if (input == null || input.isEmpty()) return def;
        String formatted = input.replace("minecraft:", "").replace(".", "_").toUpperCase().trim();
        try {
            return Particle.valueOf(formatted);
        } catch (IllegalArgumentException e) {
            return def;
        }
    }

    private Sound parseSound(String input, Sound def) {
        if (input == null || input.isBlank()) return def;
        String key = input.trim().toLowerCase(Locale.ROOT).replace("minecraft:", "");
        // Sound is no longer an enum in newer Paper versions; registry lookup works on both APIs.
        // Preserve underscores in namespaced keys (e.g. entity.ender_dragon.growl).
        if (key.contains(".")) {
            try {
                Sound sound = Registry.SOUNDS.get(NamespacedKey.minecraft(key));
                return sound != null ? sound : def;
            } catch (IllegalArgumentException e) {
                return def;
            }
        }
        for (Sound sound : Registry.SOUNDS) {
            if (sound.getKey().getKey().replace('.', '_').equals(key)) return sound;
        }
        return def;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("meteor.admin")) {
                sender.sendMessage("§cНедостаточно прав!");
                return true;
            }
            loadPluginConfig();
            sender.sendMessage("§a[Meteor] Конфигурация успешно перечитана!");
            return true;
        }

        if (!(sender instanceof Player)) {
            sender.sendMessage("§cЭту команду может использовать только игрок!");
            return true;
        }

        Player player = (Player) sender;
        if (!player.hasPermission("meteor.use")) {
            player.sendMessage("§cУ вас нет прав божественной силы для пуска метеоритов!");
            return true;
        }

        // Проверяем минимальное количество аргументов (теперь достаточно <радиус> <ник>)
        if (args.length < 2) {
            player.sendMessage("§6[Meteor] §7Использование:");
            player.sendMessage("§e/meteor <радиус> <ник_игрока> §7- сбросить метеорит на игрока");
            player.sendMessage("§e/meteor <радиус> <x> <z> §7- сбросить по координатам на поверхность");
            player.sendMessage("§e/meteor <радиус> <x> <y> <z> §7- сбросить на точную точку");
            player.sendMessage("§e/meteor reload §7- перезагрузить конфиг");
            return true;
        }

        // 1. Парсим радиус метеорита
        int radius;
        try {
            radius = Integer.parseInt(args[0]);
            if (radius <= 0) {
                player.sendMessage("§cОшибка! Радиус должен быть больше нуля!");
                return true;
            }
            radius = Math.min(radius, maxRadius);
        } catch (NumberFormatException e) {
            player.sendMessage("§cОшибка! Первым аргументом должен быть числовой радиус метеорита!");
            return true;
        }

        Location targetLocation = null;
        World world = player.getWorld();

        // 2. Логика определения цели (Игрок или Координаты)
        if (args.length == 2) {
            // Если указано всего 2 аргумента, значит второй — это ник игрока
            Player targetPlayer = Bukkit.getPlayer(args[1]);
            if (targetPlayer == null || !targetPlayer.isOnline()) {
                player.sendMessage("§cОшибка! Игрок §e" + args[1] + " §cне найден или не в сети!");
                return true;
            }
            targetLocation = targetPlayer.getLocation();
            world = targetPlayer.getWorld();
        } else {
            // Иначе парсим координаты X, Y, Z
            try {
                double targetX = Double.parseDouble(args[1]);
                double targetY;
                double targetZ;

                if (args.length >= 4) {
                    targetY = Double.parseDouble(args[2]);
                    targetZ = Double.parseDouble(args[3]);
                } else {
                    targetZ = Double.parseDouble(args[2]);
                    targetY = world.getHighestBlockYAt((int) targetX, (int) targetZ);
                }
                targetLocation = new Location(world, targetX, targetY, targetZ);
            } catch (NumberFormatException e) {
                player.sendMessage("§cОшибка! Неверный формат координат или синтаксиса команды.");
                return true;
            }
        }

        if (targetLocation == null) {
            player.sendMessage("§cОшибка генерации точки падения.");
            return true;
        }

        ItemStack handItem = player.getInventory().getItemInMainHand();
        Material handType = handItem.getType();
        Block blockUnderFeet = player.getLocation().subtract(0, 1, 0).getBlock();

        boolean hasShulkerInHand = handType.name().contains("SHULKER_BOX");
        boolean hasShulkerUnderFeet = blockUnderFeet.getType().name().contains("SHULKER_BOX");

        // Теперь тип метеорита зависит исключительно от наличия шалкера
        boolean isGift = false;
        if (shulkerSource.equals("FEET") && hasShulkerUnderFeet) {
            isGift = true;
        } else if (shulkerSource.equals("HAND") && hasShulkerInHand) {
            isGift = true;
        }

        ItemStack visualShulkerItem = null;
        Component customShulkerName = null;
        
        if (isGift) {
            if (shulkerSource.equals("FEET") && blockUnderFeet.getState() instanceof ShulkerBox) {
                ShulkerBox shulkerUnder = (ShulkerBox) blockUnderFeet.getState();
                customShulkerName = shulkerUnder.customName();
                
                visualShulkerItem = new ItemStack(blockUnderFeet.getType());
                BlockStateMeta bsm = (BlockStateMeta) visualShulkerItem.getItemMeta();
                bsm.setBlockState(shulkerUnder);
                visualShulkerItem.setItemMeta(bsm);
            } else if (shulkerSource.equals("HAND") && handItem.getItemMeta() instanceof BlockStateMeta) {
                ItemMeta handMeta = handItem.getItemMeta();
                if (handMeta != null && handMeta.hasDisplayName()) {
                    customShulkerName = handMeta.displayName();
                }
                
                visualShulkerItem = handItem.clone();
                visualShulkerItem.setAmount(1);
            }

            // Забираем шалкер, только если включено удаление предметов
            if (consumeItem && shulkerSource.equals("HAND")) {
                handItem.setAmount(handItem.getAmount() - 1);
            }
        }

        player.sendMessage("§6[Meteor] §aДревние силы приняли подношение! Метеорит радиусом §e" + radius + 
                " §aзапущен на координаты: §e" + targetLocation.getBlockX() + ", " + targetLocation.getBlockY() + ", " + targetLocation.getBlockZ());

        spawnMeteor(targetLocation, radius, isGift, visualShulkerItem, customShulkerName);
        return true;
    }

    private void spawnMeteor(Location target, int radius, boolean isGift, ItemStack visualShulkerItem, Component customShulkerName) {
        World world = target.getWorld();
        if (world == null) return;

        Location startLocation = target.clone().add(15, startHeight, 15);
        Vector direction = target.toVector().subtract(startLocation.toVector());
        double totalDistance = direction.length();
        direction.normalize().multiply(speed);

        world.playSound(startLocation, ambientSound, 3.0f, 0.7f);

        new BukkitRunnable() {
            final Location currentLoc = startLocation.clone();
            double distanceTraveled = 0;
            boolean exploded = false;

            @Override
            public void run() {
                if (exploded) {
                    cancel();
                    return;
                }

                for (int i = 0; i < 6; i++) {
                    Vector subStep = direction.clone().multiply((double) i / 6.0);
                    Location pLoc = currentLoc.clone().add(subStep);
                    world.spawnParticle(trailParticle, pLoc, 6, 0.15, 0.15, 0.15, 0.05);
                    world.spawnParticle(Particle.SMOKE, pLoc, 4, 0.2, 0.2, 0.2, 0.02);
                }

                currentLoc.add(direction);
                distanceTraveled += speed;

                boolean hitTargetY = (direction.getY() < 0 && currentLoc.getY() <= target.getY()) || (direction.getY() >= 0 && currentLoc.getY() >= target.getY());
                boolean hitSolidBlock = currentLoc.getBlock().getType().isSolid();

                if (distanceTraveled >= totalDistance || hitTargetY || hitSolidBlock) {
                    exploded = true;
                    
                    Bukkit.getScheduler().runTask(MeteorPlugin.this, () -> {
                        executeExplosion(target, radius, isGift, visualShulkerItem, customShulkerName);
                    });
                    
                    cancel();
                }
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private void executeExplosion(Location center, int radius, boolean isGift, ItemStack visualShulkerItem, Component customShulkerName) {
        World world = center.getWorld();
        if (world == null) return;

        world.playSound(center, explosionSound, 6.0f, 0.6f);
        world.playSound(center, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 5.0f, 0.5f);
        
        world.spawnParticle(explosionParticle, center, 5, 1.0, 1.0, 1.0, 0.1);

        int rSquared = radius * radius;

        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    if ((x * x) + (y * y) + (z * z) <= rSquared) {
                        Location blockLoc = center.clone().add(x, y, z);
                        Block block = world.getBlockAt(blockLoc);
                        
                        if (block.getType() == Material.BEDROCK) continue;

                        double distanceRatio = (double) ((x * x) + (y * y) + (z * z)) / rSquared;
                        if (distanceRatio < 0.5) {
                            block.setType(Material.AIR, false);
                        } else if (distanceRatio < 0.85) {
                            block.setType(Material.MAGMA_BLOCK, false);
                        } else {
                            if (random.nextDouble() < 0.3) {
                                block.setType(Material.NETHERRACK, false);
                            }
                        }
                    }
                }
            }
        }

        if (isGift && visualShulkerItem != null) {
            Location spawnLoc = center.clone().add(0.5, 0.5, 0.5);
            
            FallingBlock fallingShulker = world.spawnFallingBlock(spawnLoc, visualShulkerItem.getType().createBlockData());
            fallingShulker.setDropItem(false);
            fallingShulker.setHurtEntities(false);
            
            if (visualShulkerItem.hasItemMeta() && visualShulkerItem.getItemMeta() instanceof BlockStateMeta) {
                BlockStateMeta bsm = (BlockStateMeta) visualShulkerItem.getItemMeta();
                if (bsm.hasBlockState() && bsm.getBlockState() instanceof ShulkerBox) {
                    ShulkerBox originalBox = (ShulkerBox) bsm.getBlockState();
                    fallingShulker.setBlockState(originalBox);
                }
            }

            Bukkit.getScheduler().runTaskLater(this, () -> {
                Block finalBlock = center.getBlock();
                if (finalBlock.getState() instanceof ShulkerBox) {
                    ShulkerBox sb = (ShulkerBox) finalBlock.getState();
                    if (customShulkerName != null) {
                        sb.customName(customShulkerName);
                    }
                    sb.update(true, true);
                }
            }, 5L);
            
            for (int i = 0; i < 4; i++) {
                Block adjacent = center.getBlock().getRelative(random.nextInt(3) - 1, 1, random.nextInt(3) - 1);
                if (adjacent.getType() == Material.AIR) {
                    adjacent.setType(Material.FIRE);
                }
            }
        }
    }
}
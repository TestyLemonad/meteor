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
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
    private int magmaCoveragePercent;
    private int fireCoveragePercent;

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
        maxRadius = Math.max(1, getConfig().getInt("settings.max-radius", 25));
        startHeight = getConfig().getDouble("settings.start-height", 40.0);
        if (!Double.isFinite(startHeight) || startHeight <= 0) startHeight = 40.0;
        speed = getConfig().getDouble("settings.speed", 1.5);
        if (!Double.isFinite(speed) || speed <= 0) speed = 1.5;
        consumeItem = getConfig().getBoolean("settings.consume-item", false);
        
        shulkerSource = getConfig().getString("settings.shulker-source", "HAND").toUpperCase().trim();

        trailParticle = parseParticle(getConfig().getString("effects.trail-particle", "FLAME"), Particle.FLAME);
        explosionParticle = parseParticle(getConfig().getString("effects.explosion-particle", "EXPLOSION"), Particle.EXPLOSION);
        
        explosionSound = parseSound(getConfig().getString("effects.explosion-sound", "ENTITY_GENERIC_EXPLODE"), Sound.ENTITY_GENERIC_EXPLODE);
        ambientSound = parseSound(getConfig().getString("effects.ambient-sound", "ENTITY_GHAST_SHOOT"), Sound.ENTITY_GHAST_SHOOT);
        magmaCoveragePercent = clampPercent(getConfig().getInt("effects.crater-magma-coverage-percent", 45));
        fireCoveragePercent = clampPercent(getConfig().getInt("effects.crater-fire-coverage-percent", 45));
    }

    private int clampPercent(int percent) {
        return Math.max(0, Math.min(100, percent));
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

        if (args.length != 2 && args.length != 3 && args.length != 4) {
            player.sendMessage("§cОшибка! Используйте: /meteor <радиус> <ник|x z|x y z>");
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
        if (!Double.isFinite(targetLocation.getX()) || !Double.isFinite(targetLocation.getY())
                || !Double.isFinite(targetLocation.getZ())
                || targetLocation.getY() < world.getMinHeight()
                || targetLocation.getY() >= world.getMaxHeight()) {
            player.sendMessage("§cОшибка! Координаты должны быть конечными и находиться внутри высоты мира.");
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
        ItemStack[] shulkerContents = new ItemStack[0];
        Component customShulkerName = null;
        
        if (isGift) {
            if (shulkerSource.equals("FEET") && blockUnderFeet.getState() instanceof ShulkerBox) {
                ShulkerBox shulkerUnder = (ShulkerBox) blockUnderFeet.getState();
                customShulkerName = shulkerUnder.customName();
                shulkerContents = copyShulkerContents(shulkerUnder);
                visualShulkerItem = new ItemStack(blockUnderFeet.getType());
            } else if (shulkerSource.equals("HAND")) {
                // A plain/empty shulker may not expose BlockStateMeta on every server build.
                // Always keep a copy of the item; its state is optional, not a gift requirement.
                ItemMeta handMeta = handItem.getItemMeta();
                if (handMeta instanceof BlockStateMeta blockStateMeta && blockStateMeta.hasBlockState()
                        && blockStateMeta.getBlockState() instanceof ShulkerBox handBox) {
                    customShulkerName = handBox.customName();
                    shulkerContents = copyShulkerContents(handBox);
                }
                if (customShulkerName == null && handMeta != null && handMeta.hasDisplayName()) {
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

        spawnMeteor(targetLocation, radius, isGift, visualShulkerItem, shulkerContents, customShulkerName);
        return true;
    }

    private void spawnMeteor(Location target, int radius, boolean isGift, ItemStack visualShulkerItem,
                             ItemStack[] shulkerContents, Component customShulkerName) {
        World world = target.getWorld();
        if (world == null) return;

        // Drop straight down so an underground target is reached by boring through the soil,
        // rather than being intercepted by the first block on the surface.
        Location startLocation = target.clone().add(0, startHeight, 0);
        Vector direction = new Vector(0, -Math.max(0.1, speed), 0);
        double meteorRadius = radius;
        Vector[] shellPoints = createMeteorShell(radius);
        world.playSound(startLocation, ambientSound, 3.0f, 0.7f);

        new BukkitRunnable() {
            final Location currentLoc = startLocation.clone();
            boolean exploded = false;

            @Override
            public void run() {
                if (exploded) {
                    cancel();
                    return;
                }

                // Render a real spherical shell, not a point-sized particle trail. Its extent
                // is the same radius used for the crater and scales with the command argument.
                for (Vector point : shellPoints) {
                    Location particleLoc = currentLoc.clone().add(point);
                    world.spawnParticle(trailParticle, particleLoc, 1, 0.025, 0.025, 0.025, 0.01);
                }
                world.spawnParticle(Particle.SMOKE, currentLoc, Math.max(4, radius * 2),
                        meteorRadius * 0.45, meteorRadius * 0.45, meteorRadius * 0.45, 0.015);

                currentLoc.add(direction);
                if (currentLoc.getY() <= target.getY()) {
                    exploded = true;
                    executeExplosion(target, radius, isGift, visualShulkerItem, shulkerContents, customShulkerName);
                    cancel();
                }
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private Vector[] createMeteorShell(int radius) {
        int count = Math.min(240, Math.max(20, radius * radius * 5));
        Vector[] points = new Vector[count];
        // Evenly distribute flame points over a sphere using the Fibonacci-sphere method.
        double goldenAngle = Math.PI * (3.0 - Math.sqrt(5.0));
        for (int i = 0; i < count; i++) {
            double y = 1.0 - (2.0 * (i + 0.5) / count);
            double ring = Math.sqrt(1.0 - y * y);
            double angle = goldenAngle * i;
            points[i] = new Vector(Math.cos(angle) * ring * radius, y * radius,
                    Math.sin(angle) * ring * radius);
        }
        return points;
    }

    private boolean isVegetation(Material material) {
        String name = material.name();
        return !material.isSolid() || name.endsWith("_LEAVES") || name.contains("SAPLING")
                || name.contains("PROPAGULE") || name.contains("FLOWER") || name.contains("GRASS")
                || name.contains("FERN") || name.contains("VINE") || name.contains("MUSHROOM")
                || name.contains("BUSH") || name.contains("ROOTS") || name.contains("SEAGRASS")
                || name.contains("KELP") || name.equals("LILY_PAD");
    }

    private void spawnShockwaveSparks(Location center, int radius) {
        World world = center.getWorld();
        if (world == null) return;

        int sparks = Math.min(180, Math.max(24, radius * 10));
        double ringRadius = Math.max(1.0, radius * 0.72);
        for (int i = 0; i < sparks; i++) {
            double angle = (Math.PI * 2.0 * i) / sparks;
            Location spark = center.clone().add(Math.cos(angle) * ringRadius,
                    radius * 0.12 + random.nextDouble() * radius * 0.2,
                    Math.sin(angle) * ringRadius);
            world.spawnParticle(Particle.FLAME, spark, 2, 0.08, 0.08, 0.08, 0.14);
            if (i % 3 == 0) {
                world.spawnParticle(Particle.LAVA, spark, 1, 0.04, 0.04, 0.04, 0.06);
            }
        }
    }

    private void scatterFragments(Location center, int radius, java.util.List<BlockData> fragments) {
        World world = center.getWorld();
        if (world == null || fragments.isEmpty()) return;

        int count = Math.min(fragments.size(), Math.min(72, Math.max(12, radius * 3)));
        for (int i = 0; i < count; i++) {
            BlockData data = fragments.get(random.nextInt(fragments.size()));
            double angle = random.nextDouble() * Math.PI * 2.0;
            double distance = radius * (0.2 + random.nextDouble() * 0.65);
            int x = center.getBlockX() + (int) Math.round(Math.cos(angle) * distance);
            int z = center.getBlockZ() + (int) Math.round(Math.sin(angle) * distance);
            int surfaceY = world.getHighestBlockYAt(x, z);
            Location debrisLocation = new Location(world, x + 0.5, surfaceY + 1.0, z + 0.5);

            FallingBlock debris = world.spawnFallingBlock(debrisLocation, data);
            debris.setDropItem(false);
            debris.setHurtEntities(false);
            Vector velocity = new Vector(Math.cos(angle), 0.55 + random.nextDouble() * 0.95,
                    Math.sin(angle)).multiply(0.45 + random.nextDouble() * 0.9);
            debris.setVelocity(velocity);
        }
    }

    private void executeExplosion(Location center, int radius, boolean isGift, ItemStack visualShulkerItem,
                                  ItemStack[] shulkerContents, Component customShulkerName) {
        World world = center.getWorld();
        if (world == null) return;

        // Excavate a bowl-shaped crater based on the local terrain height. If the requested
        // impact point is underground, the bowl reaches that depth and forms a vertical bore.
        int centerX = center.getBlockX();
        int centerZ = center.getBlockZ();
        int surfaceAtImpact = world.getHighestBlockYAt(centerX, centerZ);
        Location effectCenter = center.clone();
        if (center.getY() <= surfaceAtImpact + 1.0) {
            effectCenter.setY(surfaceAtImpact + 1.0);
        }

        // Surface-level flash and shockwave remain visible even for a buried impact.
        world.playSound(effectCenter, explosionSound, 8.0f, 0.55f);
        world.playSound(effectCenter, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 7.0f, 0.45f);
        world.playSound(effectCenter, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 5.0f, 0.7f);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, effectCenter, 1, 0, 0, 0, 0);
        world.spawnParticle(explosionParticle, effectCenter, 12, Math.max(1, radius * 0.3),
                Math.max(1, radius * 0.25), Math.max(1, radius * 0.3), 0.16);
        world.spawnParticle(Particle.CLOUD, effectCenter, Math.min(180, radius * 12),
                radius * 0.5, radius * 0.22, radius * 0.5, 0.12);
        world.spawnParticle(Particle.FLAME, effectCenter, Math.min(240, radius * 16),
                radius * 0.3, radius * 0.18, radius * 0.3, 0.12);
        world.spawnParticle(Particle.LAVA, effectCenter, Math.min(100, radius * 6),
                radius * 0.28, radius * 0.12, radius * 0.28, 0.08);
        spawnShockwaveSparks(effectCenter, radius);
        int floorAtCenter = Math.min(center.getBlockY(), surfaceAtImpact - Math.max(1, (int) Math.ceil(radius * 0.65)));
        int fragmentLimit = Math.min(180, Math.max(24, radius * 8));
        List<BlockData> fragments = new ArrayList<>();
        List<Block> openCraterFloor = new ArrayList<>();
        int removedBlocks = 0;

        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                double distance = Math.sqrt(x * x + z * z);
                if (distance > radius) continue;

                int blockX = centerX + x;
                int blockZ = centerZ + z;
                int surfaceY = world.getHighestBlockYAt(blockX, blockZ);
                double ratio = distance / radius;
                double profile = Math.pow(ratio, 1.65);
                int floorY = (int) Math.floor(floorAtCenter + (surfaceY - floorAtCenter) * profile);

                int firstBlockY = Math.max(floorY, world.getMinHeight());
                int cleanupTopY = Math.min(world.getMaxHeight() - 1, surfaceY + 8);
                for (int y = firstBlockY; y <= cleanupTopY; y++) {
                    Block block = world.getBlockAt(blockX, y, blockZ);
                    Material type = block.getType();
                    if (type.isAir() || type == Material.BEDROCK) continue;

                    // Clear the crater volume; above the terrain height, remove only plants and
                    // other non-solid growth so grass, vines and flowers cannot float unsupported.
                    if (y > surfaceY && !isVegetation(type)) continue;

                    // Keep the original solid block data so recognizable terrain/building pieces
                    // are thrown as debris. Plants and fluids are cleared but not used as debris.
                    if (y <= surfaceY && !block.isLiquid() && !isVegetation(type)
                            && !(block.getState() instanceof TileState)) {
                        BlockData data = block.getBlockData().clone();
                        removedBlocks++;
                        if (fragments.size() < fragmentLimit) {
                            fragments.add(data);
                        } else {
                            int replacement = random.nextInt(removedBlocks);
                            if (replacement < fragmentLimit) fragments.set(replacement, data);
                        }
                    }
                    block.setType(Material.AIR, false);
                }

                if (floorY >= world.getMinHeight() && floorY < world.getMaxHeight()) {
                    Block floor = world.getBlockAt(blockX, floorY, blockZ);
                    if (floor.getType().isAir()) openCraterFloor.add(floor);
                }
            }
        }

        // Pick an exact randomized share of floor blocks, so configured coverage stays
        // predictable even for small craters. Fire coverage is a share of the magma patches.
        Collections.shuffle(openCraterFloor, random);
        int magmaCount = (int) Math.round(openCraterFloor.size() * magmaCoveragePercent / 100.0);
        int fireCount = (int) Math.round(magmaCount * fireCoveragePercent / 100.0);
        for (int i = 0; i < magmaCount; i++) {
            Block magma = openCraterFloor.get(i);
            magma.setType(Material.MAGMA_BLOCK, false);
            if (i < fireCount && magma.getY() + 1 < world.getMaxHeight()) {
                Block fire = world.getBlockAt(magma.getX(), magma.getY() + 1, magma.getZ());
                if (fire.getType().isAir()) fire.setType(Material.FIRE, false);
            }
        }

        scatterFragments(center, radius, fragments);

        if (isGift && visualShulkerItem != null) {
            placeGift(world, center, floorAtCenter, visualShulkerItem, shulkerContents, customShulkerName);
        }
    }

    private ItemStack[] copyShulkerContents(ShulkerBox sourceBox) {
        ItemStack[] source = sourceBox.getSnapshotInventory().getContents();
        boolean snapshotHasItems = false;
        for (ItemStack item : source) {
            if (item != null && item.getType() != Material.AIR) {
                snapshotHasItems = true;
                break;
            }
        }
        // Some server implementations expose the item-state inventory via getInventory()
        // while its snapshot view is empty; use it as a defensive fallback when nonempty.
        if (!snapshotHasItems) {
            ItemStack[] liveContents = sourceBox.getInventory().getContents();
            for (ItemStack item : liveContents) {
                if (item != null && item.getType() != Material.AIR) {
                    source = liveContents;
                    break;
                }
            }
        }
        return copyItems(source);
    }

    private ItemStack[] copyItems(ItemStack[] source) {
        ItemStack[] copy = new ItemStack[source.length];
        for (int i = 0; i < source.length; i++) {
            if (source[i] != null) copy[i] = source[i].clone();
        }
        return copy;
    }

    private void placeGift(World world, Location center, int craterFloorY, ItemStack shulkerItem,
                           ItemStack[] contents, Component fallbackName) {
        int x = center.getBlockX();
        int z = center.getBlockZ();
        int giftY = Math.min(world.getMaxHeight() - 1, craterFloorY + 1);
        if (giftY <= world.getMinHeight()) return;

        Block support = world.getBlockAt(x, giftY - 1, z);
        if (!support.getType().isSolid()) {
            support.setType(Material.BASALT, false);
        }

        Block giftBlock = world.getBlockAt(x, giftY, z);
        giftBlock.setType(Material.AIR, false);
        giftBlock.setType(shulkerItem.getType(), false);
        if (!(giftBlock.getState() instanceof ShulkerBox placedBox)) return;

        // Mutate the block state's snapshot inventory before update. Using getInventory() here
        // can target the live inventory and then be overwritten by the state's empty snapshot.
        placedBox.getSnapshotInventory().setContents(copyItems(contents));
        if (fallbackName != null) placedBox.customName(fallbackName);
        placedBox.update(true, false);
    }
}

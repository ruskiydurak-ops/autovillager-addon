package dev.xetpy.autovillager;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

public class AutoVillager extends Module {
    private enum State { WAIT_JOB, WAIT_TRADES, BREAK, WAIT_UNEMPLOYED, PLACE }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<String> needEnchant = sgGeneral.add(new StringSetting.Builder()
        .name("enchant")
        .description("Enchantment id, for example mending. Empty means any.")
        .defaultValue("")
        .build()
    );

    private final Setting<Boolean> requireMaxLevel = sgGeneral.add(new BoolSetting.Builder()
        .name("required-max-level")
        .description("Whether the enchantment must be at max level.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> maxPriceDiff = sgGeneral.add(new IntSetting.Builder()
        .name("max-diff-max-price")
        .description("How many emeralds above the minimum price are acceptable.")
        .defaultValue(10)
        .min(0)
        .build()
    );

    private final Setting<Integer> addXPos = offset("add-x-pos");
    private final Setting<Integer> addYPos = offset("add-y-pos");
    private final Setting<Integer> addZPos = offset("add-z-pos");

    private final Setting<Boolean> swingHand = sgGeneral.add(new BoolSetting.Builder()
        .name("swing-hand")
        .description("Swing hand client side.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay")
        .description("Delay between actions in ticks (20 ticks = 1 second).")
        .defaultValue(5)
        .min(1)
        .build()
    );

    private State state;
    private BlockPos lecternPos;
    private int timer;
    private int waited;

    public AutoVillager() {
        super(Categories.Player, "auto-villager", "Rerolls librarian trades until the wanted book appears.");
    }

    private Setting<Integer> offset(String name) {
        return sgGeneral.add(new IntSetting.Builder()
            .name(name)
            .description("Lectern position relative to the player.")
            .defaultValue(0)
            .build()
        );
    }

    @Override
    public void onActivate() {
        if (mc.player == null || mc.level == null) {
            toggle();
            return;
        }

        lecternPos = mc.player.blockPosition().offset(addXPos.get(), addYPos.get(), addZPos.get());
        timer = 0;
        waited = 0;

        if (isLectern()) state = State.WAIT_JOB;
        else if (mc.level.getBlockState(lecternPos).canBeReplaced()) state = State.PLACE;
        else {
            error("There is another block at the lectern position. Check add-x/y/z-pos.");
            toggle();
        }
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (timer > 0) {
            timer--;
            return;
        }

        switch (state) {
            case WAIT_JOB -> openTrades();
            case WAIT_TRADES -> readTrades();
            case BREAK -> breakLectern();
            case WAIT_UNEMPLOYED -> {
                // Give up waiting after 5 seconds: the villager may be out of sight.
                if (findVillager(VillagerProfession.LIBRARIAN) == null || ++waited > 100) next(State.PLACE);
            }
            case PLACE -> placeLectern();
        }
    }

    private void openTrades() {
        if (!isLectern()) {
            next(State.PLACE);
            return;
        }

        Villager villager = findVillager(VillagerProfession.LIBRARIAN);
        if (villager == null) return;

        EntityHitResult hit = new EntityHitResult(villager, villager.getBoundingBox().getCenter());
        mc.gameMode.interact(mc.player, villager, hit, InteractionHand.MAIN_HAND);
        next(State.WAIT_TRADES);
    }

    private void readTrades() {
        if (!(mc.player.containerMenu instanceof MerchantMenu menu) || menu.getOffers().isEmpty()) {
            // No trade window after 2 seconds: try again.
            if (++waited > 40) next(State.WAIT_JOB);
            return;
        }

        MerchantOffers offers = menu.getOffers();
        boolean found = false;
        for (MerchantOffer offer : offers) {
            if (isWanted(offer)) {
                found = true;
                break;
            }
        }

        if (found) {
            info("Found the wanted book. Trade with the villager once to lock it in.");
            toggle();
        } else {
            mc.player.closeContainer();
            next(State.BREAK);
        }
    }

    private boolean isWanted(MerchantOffer offer) {
        ItemStack book = offer.getResult();
        if (!book.is(Items.ENCHANTED_BOOK)) return false;

        ItemEnchantments enchantments = book.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        String wanted = needEnchant.get().trim();
        Identifier wantedId = wanted.isEmpty() ? null : Identifier.tryParse(wanted);
        if (!wanted.isEmpty() && wantedId == null) return false;

        for (var entry : enchantments.entrySet()) {
            Holder<Enchantment> enchantment = entry.getKey();
            if (wantedId != null && !enchantment.unwrapKey().map(ResourceKey::identifier).map(wantedId::equals).orElse(false)) continue;

            int level = entry.getIntValue();
            if (requireMaxLevel.get() && level != enchantment.value().getMaxLevel()) continue;

            int minCost = 2 + level * 3;
            if (enchantment.is(EnchantmentTags.DOUBLE_TRADE_PRICE)) minCost *= 2;
            minCost = Math.min(minCost, 64);

            if (offer.getCostA().getCount() - minCost <= maxPriceDiff.get()) return true;
        }
        return false;
    }

    private void breakLectern() {
        if (!isLectern()) {
            next(State.WAIT_UNEMPLOYED);
            return;
        }

        FindItemResult axe = InvUtils.findInHotbar(stack -> stack.getItem() instanceof AxeItem);
        if (axe.found()) InvUtils.swap(axe.slot(), false);

        BlockUtils.breakBlock(lecternPos, swingHand.get());
    }

    private void placeLectern() {
        if (isLectern()) {
            next(State.WAIT_JOB);
            return;
        }

        FindItemResult lectern = InvUtils.findInHotbar(Items.LECTERN);
        if (!lectern.found()) return;

        BlockUtils.place(lecternPos, lectern, 50);
        timer = delay.get();
    }

    private Villager findVillager(ResourceKey<VillagerProfession> profession) {
        Vec3 center = Vec3.atCenterOf(lecternPos);
        Villager best = null;
        for (Villager villager : mc.level.getEntitiesOfClass(Villager.class, new AABB(lecternPos).inflate(4),
            v -> v.getVillagerData().profession().is(profession) && v.getVillagerData().level() == 1)) {
            if (mc.player.distanceTo(villager) > 4) continue;
            if (best == null || villager.distanceToSqr(center) < best.distanceToSqr(center)) best = villager;
        }
        return best;
    }

    private boolean isLectern() {
        return mc.level.getBlockState(lecternPos).is(Blocks.LECTERN);
    }

    private void next(State newState) {
        state = newState;
        timer = delay.get();
        waited = 0;
    }
}

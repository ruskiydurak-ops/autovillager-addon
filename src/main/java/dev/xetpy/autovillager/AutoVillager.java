package dev.xetpy.autovillager;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Blocks;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.item.AxeItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.Registries;
import net.minecraft.screen.MerchantScreenHandler;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.village.TradeOffer;
import net.minecraft.village.TradeOfferList;
import net.minecraft.village.VillagerProfession;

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
        if (mc.player == null || mc.world == null) {
            toggle();
            return;
        }

        lecternPos = mc.player.getBlockPos().add(addXPos.get(), addYPos.get(), addZPos.get());
        timer = 0;
        waited = 0;

        if (isLectern()) state = State.WAIT_JOB;
        else if (mc.world.getBlockState(lecternPos).isReplaceable()) state = State.PLACE;
        else {
            error("There is another block at the lectern position. Check add-x/y/z-pos.");
            toggle();
        }
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;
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

        VillagerEntity villager = findVillager(VillagerProfession.LIBRARIAN);
        if (villager == null) return;

        mc.interactionManager.interactEntity(mc.player, villager, Hand.MAIN_HAND);
        next(State.WAIT_TRADES);
    }

    private void readTrades() {
        if (!(mc.player.currentScreenHandler instanceof MerchantScreenHandler handler) || handler.getRecipes().isEmpty()) {
            // No trade window after 2 seconds: try again.
            if (++waited > 40) next(State.WAIT_JOB);
            return;
        }

        TradeOfferList offers = handler.getRecipes();
        boolean found = false;
        for (TradeOffer offer : offers) {
            if (isWanted(offer)) {
                found = true;
                break;
            }
        }

        if (found) {
            info("Found the wanted book. Trade with the villager once to lock it in.");
            toggle();
        } else {
            mc.player.closeHandledScreen();
            next(State.BREAK);
        }
    }

    private boolean isWanted(TradeOffer offer) {
        ItemStack book = offer.getSellItem();
        if (book.getItem() != Items.ENCHANTED_BOOK || book.getNbt() == null) return false;

        NbtList list = book.getNbt().getList("StoredEnchantments", 10);
        if (list.isEmpty()) return false;

        NbtCompound tag = list.getCompound(0);
        Identifier id = Identifier.tryParse(tag.getString("id"));
        if (id == null) return false;

        String wanted = needEnchant.get().trim();
        if (!wanted.isEmpty() && !id.equals(Identifier.tryParse(wanted))) return false;

        Enchantment enchantment = Registries.ENCHANTMENT.get(id);
        if (enchantment == null) return false;

        int level = tag.getInt("lvl");
        if (requireMaxLevel.get() && level != enchantment.getMaxLevel()) return false;

        int minCost = 2 + level * 3;
        if (enchantment.isTreasure()) minCost *= 2;
        minCost = Math.min(minCost, 64);

        return offer.getAdjustedFirstBuyItem().getCount() - minCost <= maxPriceDiff.get();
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

    private VillagerEntity findVillager(VillagerProfession profession) {
        VillagerEntity best = null;
        for (VillagerEntity villager : mc.world.getEntitiesByClass(VillagerEntity.class, new Box(lecternPos).expand(4),
            v -> v.getVillagerData().getProfession() == profession && v.getVillagerData().getLevel() == 1)) {
            if (mc.player.distanceTo(villager) > 4) continue;
            if (best == null || villager.squaredDistanceTo(lecternPos.toCenterPos()) < best.squaredDistanceTo(lecternPos.toCenterPos())) {
                best = villager;
            }
        }
        return best;
    }

    private boolean isLectern() {
        return mc.world.getBlockState(lecternPos).isOf(Blocks.LECTERN);
    }

    private void next(State newState) {
        state = newState;
        timer = delay.get();
        waited = 0;
    }
}

package pl.prezenty;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

public class Prezenty implements ClientModInitializer {
    private static final int ZASIEG = 16;          // promien szukania gabek
    private static final int CZAS_UCIECZKI = 400;  // 20 sekund (20 tickow = 1 s)

    private enum Stan { ZBIERANIE, UCIECZKA, POWROT }

    private boolean wlaczony = false;
    private Stan stan = Stan.ZBIERANIE;
    private Vec3d dom;
    private int czas = 0;
    private int ostatniHurt = 0;

    @Override
    public void onInitializeClient() {
        KeyBinding klawisz = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "Zbieracz prezentow", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_X, "Prezenty"));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.player == null || mc.world == null) {
                wlaczony = false;
                return;
            }
            while (klawisz.wasPressed()) {
                wlaczony = !wlaczony;
                stan = Stan.ZBIERANIE;
                dom = mc.player.getPos();
                pusc(mc);
                info(mc, wlaczony ? "Zbieracz WLACZONY" : "Zbieracz WYLACZONY");
            }
            if (wlaczony) tick(mc);
        });
    }

    private void tick(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        boolean uderzony = p.hurtTime > ostatniHurt;
        ostatniHurt = p.hurtTime;
        pusc(mc);

        DamageSource zrodlo = p.getRecentDamageSource();
        if (uderzony && stan != Stan.UCIECZKA && zrodlo != null
                && zrodlo.getAttacker() instanceof PlayerEntity) {
            if (!p.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA) || slotFajerwerki(p) < 0) {
                wlaczony = false;
                info(mc, "Brak elytry lub fajerwerkow! Zbieracz wylaczony");
                return;
            }
            stan = Stan.UCIECZKA;
            czas = 0;
        }

        switch (stan) {
            case ZBIERANIE -> zbieraj(mc);
            case UCIECZKA -> uciekaj(mc);
            case POWROT -> wracaj(mc);
        }
    }

    private void zbieraj(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        BlockPos cel = null;
        double najblizej = Double.MAX_VALUE;
        BlockPos start = p.getBlockPos();

        for (BlockPos pos : BlockPos.iterate(start.add(-ZASIEG, -3, -ZASIEG), start.add(ZASIEG, 4, ZASIEG))) {
            var blok = mc.world.getBlockState(pos);
            if (!blok.isOf(Blocks.SPONGE) && !blok.isOf(Blocks.WET_SPONGE)) continue;
            double d = pos.getSquaredDistance(p.getPos());
            if (d < najblizej) {
                najblizej = d;
                cel = pos.toImmutable();
            }
        }

        if (cel == null) {
            if (p.getPos().distanceTo(dom) > 2) idz(mc, dom);
            return;
        }

        Vec3d srodek = Vec3d.ofCenter(cel);
        if (p.getEyePos().distanceTo(srodek) <= 4.0) {
            patrz(p, srodek);
            Vec3d r = p.getEyePos().subtract(srodek);
            if (p.age % 10 == 0) { // klik co pol sekundy
                BlockHitResult trafienie = new BlockHitResult(srodek, Direction.getFacing(r.x, r.y, r.z), cel, false);
                mc.interactionManager.interactBlock(p, Hand.MAIN_HAND, trafienie);
                p.swingHand(Hand.MAIN_HAND);
            }
        } else {
            idz(mc, srodek);
        }
    }

    private void idz(MinecraftClient mc, Vec3d cel) {
        ClientPlayerEntity p = mc.player;
        patrz(p, cel);
        p.setPitch(0);
        mc.options.forwardKey.setPressed(true);
        if (p.horizontalCollision) mc.options.jumpKey.setPressed(true);
    }

    private void uciekaj(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        czas++;
        if (!p.isGliding()) {
            wystartuj(mc);
        } else {
            p.setPitch(czas < 40 ? -40 : -3);
            if (czas > 100) p.setYaw(p.getYaw() + 4); // krazy zamiast leciec w dal
            if (czas % 40 == 10) fajerwerk(mc);
        }
        if (czas >= CZAS_UCIECZKI) stan = Stan.POWROT;
    }

    private void wracaj(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        czas++;
        if (!p.isGliding()) {
            if (p.isOnGround()) stan = Stan.ZBIERANIE; // dalej dojdzie pieszo
            else wystartuj(mc);
            return;
        }
        double dx = dom.x - p.getX();
        double dz = dom.z - p.getZ();
        if (Math.sqrt(dx * dx + dz * dz) > 20) {
            patrz(p, new Vec3d(dom.x, p.getEyeY(), dom.z));
            p.setPitch(p.getY() < dom.y + 25 ? -20 : 5);
            if (czas % 50 == 0) fajerwerk(mc);
        } else {
            p.setYaw(p.getYaw() + 6); // schodzi spirala
            p.setPitch(25);
        }
    }

    private void wystartuj(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p.isOnGround()) {
            mc.options.jumpKey.setPressed(true);
        } else if (p.getVelocity().y < 0 && p.checkGliding()) {
            p.networkHandler.sendPacket(new ClientCommandC2SPacket(p, ClientCommandC2SPacket.Mode.START_FALL_FLYING));
            p.setPitch(-40);
            fajerwerk(mc);
        }
    }

    private int slotFajerwerki(ClientPlayerEntity p) {
        for (int i = 0; i < 9; i++) {
            if (p.getInventory().getStack(i).isOf(Items.FIREWORK_ROCKET)) return i;
        }
        return -1;
    }

    private void fajerwerk(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        int slot = slotFajerwerki(p);
        if (slot < 0) return;
        int poprzedni = p.getInventory().selectedSlot;
        p.getInventory().selectedSlot = slot;
        mc.interactionManager.interactItem(p, Hand.MAIN_HAND);
        p.getInventory().selectedSlot = poprzedni;
    }

    private void patrz(ClientPlayerEntity p, Vec3d cel) {
        Vec3d d = cel.subtract(p.getEyePos());
        p.setYaw((float) Math.toDegrees(Math.atan2(d.z, d.x)) - 90f);
        p.setPitch((float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z))));
    }

    private void pusc(MinecraftClient mc) {
        mc.options.forwardKey.setPressed(false);
        mc.options.jumpKey.setPressed(false);
    }

    private void info(MinecraftClient mc, String tekst) {
        mc.player.sendMessage(Text.literal(tekst), true);
    }
}

package com.myname.mymodid;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.relauncher.Side;

/**
 * After the normal world tick, calls updateEntity() (multiplier - 1) extra times on every matching machine.
 * GregTech machines are BaseMetaTileEntity, so we look up the inner meta tile entity by reflection (no GT
 * compile dependency) and match on its class hierarchy instead.
 */
public class MultiTickHandler {

    private static final Method NO_METHOD;
    static {
        try {
            NO_METHOD = Object.class.getMethod("hashCode");
        } catch (NoSuchMethodException e) {
            throw new RuntimeException(e);
        }
    }

    /** TileEntity class -> getMetaTileEntity() (or NO_METHOD). */
    private final Map<Class<?>, Method> metaGetters = new HashMap<Class<?>, Method>();
    /** Class actually used for matching -> boost or not. */
    private final Map<Class<?>, Boolean> decisions = new HashMap<Class<?>, Boolean>();
    /** Classes that threw during an extra update; never boosted again this session. */
    private final Set<Class<?>> broken = new HashSet<Class<?>>();

    @SubscribeEvent
    public void onWorldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.side != Side.SERVER) return;

        final int extra = Config.multiplier - 1;
        if (extra <= 0) return;

        World world = event.world;
        long deadline = Config.budgetMs > 0 ? System.nanoTime() + Config.budgetMs * 1000000L : Long.MAX_VALUE;

        // Snapshot: updateEntity() may add/remove tile entities.
        @SuppressWarnings("unchecked")
        List<TileEntity> snapshot = new ArrayList<TileEntity>(world.loadedTileEntityList);

        for (TileEntity te : snapshot) {
            if (te.isInvalid() || !te.hasWorldObj() || !te.canUpdate()) continue;

            Class<?> key = matchKey(te);
            if (key == null || broken.contains(key) || !shouldBoost(key)) continue;

            if (System.nanoTime() > deadline) break;

            try {
                for (int i = 0; i < extra && !te.isInvalid(); i++) {
                    te.updateEntity();
                }
            } catch (Throwable t) {
                broken.add(key);
                System.err.println("[multitick] " + key.getName() + " threw during an extra update, disabling it: " + t);
                t.printStackTrace();
            }
        }
    }

    /** The class to match on: the GT meta tile entity if there is one, else the tile entity itself. */
    private Class<?> matchKey(TileEntity te) {
        Class<?> teClass = te.getClass();
        Method getter = metaGetters.get(teClass);
        if (getter == null && !metaGetters.containsKey(teClass)) {
            try {
                getter = teClass.getMethod("getMetaTileEntity");
            } catch (NoSuchMethodException e) {
                getter = NO_METHOD;
            }
            metaGetters.put(teClass, getter);
        }
        if (getter == null || getter == NO_METHOD) return teClass;

        try {
            Object meta = getter.invoke(te);
            return meta == null ? null : meta.getClass();
        } catch (Throwable t) {
            return null;
        }
    }

    private boolean shouldBoost(Class<?> key) {
        Boolean cached = decisions.get(key);
        if (cached != null) return cached;

        boolean included = false;
        boolean excluded = false;
        for (Class<?> c = key; c != null; c = c.getSuperclass()) {
            String name = c.getName();
            for (String s : Config.include) if (!s.isEmpty() && name.contains(s)) included = true;
            for (String s : Config.exclude) if (!s.isEmpty() && name.contains(s)) excluded = true;
        }
        boolean result = included && !excluded;
        decisions.put(key, result);
        return result;
    }
}

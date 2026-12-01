package com.myname.mymodid;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

/**
 * Reads every GregTech recipe map by reflection, so it compiles and runs against both the old
 * (gregtech.api.util.GT_Recipe$GT_Recipe_Map) and new (gregtech.api.recipe.RecipeMap) class layouts.
 */
final class GTRecipes {

    private static final Map<Class<?>, Map<String, Field>> CACHE = new HashMap<>();

    static int[] load(Graph g, double emcPerEU, double tierSurcharge) {
        int ok = 0, bad = 0;
        Collection<?> maps;
        try {
            maps = recipeMaps();
        } catch (Throwable t) {
            EMCBalance.LOG.error("Could not find GregTech recipe maps", t);
            return new int[] { 0, 0 };
        }
        for (Object map : maps) {
            Collection<?> list;
            try {
                list = recipesOf(map);
            } catch (Throwable t) {
                continue;
            }
            for (Object r : list) {
                try {
                    if (add(g, r, emcPerEU, tierSurcharge)) ok++;
                } catch (Throwable t) {
                    bad++;
                }
            }
        }
        return new int[] { ok, bad };
    }

    private static Collection<?> recipeMaps() throws Exception {
        try {
            Class<?> c = Class.forName("gregtech.api.recipe.RecipeMap");
            return ((Map<?, ?>) c.getField("ALL_RECIPE_MAPS")
                .get(null)).values();
        } catch (Throwable ignored) {}
        Class<?> c = Class.forName("gregtech.api.util.GT_Recipe$GT_Recipe_Map");
        return (Collection<?>) c.getField("sMappings")
            .get(null);
    }

    private static Collection<?> recipesOf(Object map) throws Exception {
        try {
            Method m = map.getClass()
                .getMethod("getAllRecipes");
            return (Collection<?>) m.invoke(map);
        } catch (NoSuchMethodException ignored) {}
        return (Collection<?>) field(map.getClass(), "mRecipeList").get(map);
    }

    private static Field field(Class<?> c, String name) {
        Map<String, Field> m = CACHE.computeIfAbsent(c, k -> new HashMap<>());
        if (m.containsKey(name)) return m.get(name);
        Field f = null;
        try {
            f = c.getField(name);
        } catch (Throwable ignored) {}
        m.put(name, f);
        return f;
    }

    private static Object get(Object o, String name) throws Exception {
        Field f = field(o.getClass(), name);
        return f == null ? null : f.get(o);
    }

    static int tier(int eut) {
        int t = 0;
        long v = 8;
        while (v < eut && t < 14) {
            v *= 4;
            t++;
        }
        return t;
    }

    private static boolean add(Graph g, Object r, double emcPerEU, double surcharge) throws Exception {
        if (Boolean.TRUE.equals(get(r, "mFakeRecipe"))) return false;
        if (Boolean.FALSE.equals(get(r, "mEnabled"))) return false;

        ItemStack[] ins = (ItemStack[]) get(r, "mInputs");
        ItemStack[] outs = (ItemStack[]) get(r, "mOutputs");
        FluidStack[] fins = (FluidStack[]) get(r, "mFluidInputs");
        FluidStack[] fouts = (FluidStack[]) get(r, "mFluidOutputs");
        int[] chances = (int[]) get(r, "mChances");
        Object eutO = get(r, "mEUt"), durO = get(r, "mDuration");
        int eut = eutO instanceof Integer ? (Integer) eutO : 0;
        int dur = durO instanceof Integer ? (Integer) durO : 0;

        Map<String, Double> in = new LinkedHashMap<>();
        Map<String, Double> out = new LinkedHashMap<>();

        if (ins != null) for (ItemStack s : ins) {
            if (s == null || s.getItem() == null || s.stackSize <= 0) continue; // 0 = not consumed (circuits etc.)
            if (s.getItemDamage() == 32767) return false; // wildcard input, can't price
            in.merge(g.reg(s), (double) s.stackSize, Double::sum);
        }
        if (fins != null) for (FluidStack f : fins) {
            if (f == null || f.getFluid() == null) continue;
            in.merge(
                "f:" + f.getFluid()
                    .getName(),
                (double) f.amount,
                Double::sum);
        }
        if (outs != null) for (int i = 0; i < outs.length; i++) {
            ItemStack s = outs[i];
            if (s == null || s.getItem() == null || s.stackSize <= 0) continue;
            double chance = (chances != null && i < chances.length && chances[i] > 0) ? chances[i] / 10000.0 : 1.0;
            out.merge(g.reg(s), s.stackSize * chance, Double::sum);
        }
        if (fouts != null) for (FluidStack f : fouts) {
            if (f == null || f.getFluid() == null) continue;
            out.merge(
                "f:" + f.getFluid()
                    .getName(),
                (double) f.amount,
                Double::sum);
        }

        double energy = (double) eut * dur * emcPerEU * (1.0 + surcharge * tier(eut));
        g.add(in, out, energy);
        return true;
    }
}

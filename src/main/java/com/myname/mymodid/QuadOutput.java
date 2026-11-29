package com.example.quadoutput;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.FurnaceRecipes;
import net.minecraft.item.crafting.IRecipe;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.fluids.FluidStack;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLLoadCompleteEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;

/**
 * Multiplies the output of recipes by a configurable factor (default 4).
 *
 * GregTech is touched only through reflection, so this compiles without GT on the
 * classpath and tolerates the GT_Recipe -> GTRecipe rename between GTNH versions.
 */
@Mod(
    modid = QuadOutput.MODID,
    name = "Quad Output",
    version = "1.0.0",
    acceptableRemoteVersions = "*",
    dependencies = "after:gregtech")
public class QuadOutput {

    public static final String MODID = "quadoutput";
    private static final Logger LOG = LogManager.getLogger(MODID);

    private int multiplier = 4;
    private boolean capToMaxStack = true;
    private boolean affectCrafting = true;
    private boolean affectFurnace = true;
    private boolean affectGregTech = true;
    private boolean affectFluids = true;

    /** Identity-based so a stack shared between recipes is only multiplied once. */
    private final Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        Configuration cfg = new Configuration(event.getSuggestedConfigurationFile());
        multiplier = cfg.getInt("multiplier", "general", 4, 1, 64, "Output multiplier.");
        capToMaxStack = cfg.getBoolean(
            "capToMaxStack",
            "general",
            true,
            "Never exceed an item's max stack size (safer; 4x of a full stack stays a full stack).");
        affectCrafting = cfg.getBoolean("affectCrafting", "general", true, "Multiply crafting table recipes.");
        affectFurnace = cfg.getBoolean("affectFurnace", "general", true, "Multiply vanilla furnace smelting recipes.");
        affectGregTech = cfg.getBoolean("affectGregTech", "general", true, "Multiply GregTech machine recipes.");
        affectFluids = cfg.getBoolean("affectFluids", "general", true, "Also multiply GregTech fluid outputs.");
        if (cfg.hasChanged()) cfg.save();
    }

    // Runs after every mod (GregTech included) has registered its recipes.
    @Mod.EventHandler
    public void loadComplete(FMLLoadCompleteEvent event) {
        if (multiplier <= 1) return;
        if (affectCrafting) LOG.info("Multiplied {} crafting recipes by {}", multiplyCrafting(), multiplier);
        if (affectFurnace) LOG.info("Multiplied {} furnace recipes by {}", multiplyFurnace(), multiplier);
        if (affectGregTech) LOG.info("Multiplied {} GregTech recipes by {}", multiplyGregTech(), multiplier);
    }

    // ---------------------------------------------------------------- crafting

    @SuppressWarnings("unchecked")
    private int multiplyCrafting() {
        int count = 0;
        List<IRecipe> recipes = CraftingManager.getInstance()
            .getRecipeList();
        for (IRecipe recipe : recipes) {
            if (multiplyStack(recipe.getRecipeOutput())) count++;
        }
        return count;
    }

    // ---------------------------------------------------------------- furnace

    private int multiplyFurnace() {
        int count = 0;
        FurnaceRecipes furnace = FurnaceRecipes.smelting();
        // Recipes registered with ItemStack inputs / vanilla item+block inputs
        for (Object out : furnace.getSmeltingList()
            .values()) {
            if (out instanceof ItemStack && multiplyStack((ItemStack) out)) count++;
        }
        // Forge's metadata-aware table (private field), where most modded recipes live
        try {
            Field f = FurnaceRecipes.class.getDeclaredField("metaSmeltingList");
            f.setAccessible(true);
            Map<?, ?> meta = (Map<?, ?>) f.get(furnace);
            for (Object out : meta.values()) {
                if (out instanceof ItemStack && multiplyStack((ItemStack) out)) count++;
            }
        } catch (Throwable t) {
            LOG.warn("Could not access the metadata furnace recipe table", t);
        }
        return count;
    }

    // --------------------------------------------------------------- gregtech

    private int multiplyGregTech() {
        List<Object> recipes = collectGregTechRecipes();
        if (recipes.isEmpty()) {
            LOG.warn("No GregTech recipes found (GregTech missing, or its API changed).");
            return 0;
        }
        int count = 0;
        Set<Object> done = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        for (Object recipe : recipes) {
            if (!done.add(recipe)) continue;
            boolean changed = false;
            Object items = getField(recipe, "mOutputs");
            if (items instanceof ItemStack[]) {
                for (ItemStack s : (ItemStack[]) items) changed |= multiplyStack(s);
            }
            if (affectFluids) {
                Object fluids = getField(recipe, "mFluidOutputs");
                if (fluids instanceof FluidStack[]) {
                    for (FluidStack f : (FluidStack[]) fluids) changed |= multiplyFluid(f);
                }
            }
            if (changed) count++;
        }
        return count;
    }

    private List<Object> collectGregTechRecipes() {
        List<Object> out = new ArrayList<Object>();
        // Newer GTNH: gregtech.api.recipe.RecipeMap.ALL_RECIPE_MAPS + getAllRecipes()
        try {
            Class<?> mapClass = Class.forName("gregtech.api.recipe.RecipeMap");
            Map<?, ?> maps = (Map<?, ?>) mapClass.getField("ALL_RECIPE_MAPS")
                .get(null);
            Method getAll = mapClass.getMethod("getAllRecipes");
            for (Object map : maps.values()) {
                Collection<?> col = (Collection<?>) getAll.invoke(map);
                if (col != null) out.addAll(col);
            }
            return out;
        } catch (ClassNotFoundException e) {
            // fall through to legacy
        } catch (Throwable t) {
            LOG.warn("New-style GregTech recipe lookup failed, trying legacy", t);
        }
        // Older GTNH: GT_Recipe$GT_Recipe_Map.sMappings, each with mRecipeList
        try {
            Class<?> mapClass = Class.forName("gregtech.api.util.GT_Recipe$GT_Recipe_Map");
            Collection<?> maps = (Collection<?>) mapClass.getField("sMappings")
                .get(null);
            for (Object map : maps) {
                Collection<?> col = (Collection<?>) mapClass.getField("mRecipeList")
                    .get(map);
                if (col != null) out.addAll(col);
            }
        } catch (ClassNotFoundException e) {
            // GregTech not installed
        } catch (Throwable t) {
            LOG.warn("Legacy GregTech recipe lookup failed", t);
        }
        return out;
    }

    private static Object getField(Object target, String name) {
        try {
            Field f = target.getClass()
                .getField(name);
            return f.get(target);
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------------------------------------------------------- helpers

    private boolean multiplyStack(ItemStack s) {
        if (s == null || !seen.add(s)) return false;
        long n = (long) s.stackSize * multiplier;
        if (capToMaxStack) n = Math.min(n, s.getMaxStackSize());
        if (n == s.stackSize) return false;
        s.stackSize = (int) Math.min(n, Integer.MAX_VALUE);
        return true;
    }

    private boolean multiplyFluid(FluidStack f) {
        if (f == null || !seen.add(f)) return false;
        f.amount = (int) Math.min((long) f.amount * multiplier, Integer.MAX_VALUE);
        return true;
    }
}

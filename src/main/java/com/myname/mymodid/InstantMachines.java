package com.myname.mymodid;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import net.minecraftforge.common.config.Configuration;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLLoadCompleteEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;

/**
 * Sets the processing time of every GregTech machine recipe to a fixed number of ticks (default 1).
 * Power draw (EU/t) and voltage requirements are NOT changed.
 *
 * GregTech is accessed only through reflection, so this compiles without GT on the classpath and
 * tolerates the GT_Recipe -> GTRecipe rename between GTNH versions.
 */
@Mod(
    modid = InstantMachines.MODID,
    name = "Instant Machines",
    version = "1.0.0",
    acceptableRemoteVersions = "*",
    dependencies = "after:gregtech")
public class InstantMachines {

    public static final String MODID = "instantmachines";
    private static final Logger LOG = LogManager.getLogger(MODID);

    private int targetTicks = 1;
    private String[] skipMapsContaining = { "fuel" };

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        Configuration cfg = new Configuration(event.getSuggestedConfigurationFile());
        targetTicks = cfg
            .getInt("targetTicks", "general", 1, 1, 1200, "Duration (in ticks) every machine recipe is set to.");
        skipMapsContaining = cfg.getStringList(
            "skipMapsContaining",
            "general",
            new String[] { "fuel" },
            "Recipe maps whose name contains any of these (case-insensitive) are left alone. "
                + "Default skips generator fuel maps, where 'duration' is not a processing time.");
        if (cfg.hasChanged()) cfg.save();
    }

    // Runs after every mod (GregTech included) has registered its recipes.
    @Mod.EventHandler
    public void loadComplete(FMLLoadCompleteEvent event) {
        int changed = 0;
        Set<Object> done = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        for (Object[] entry : collectRecipeMaps()) {
            String name = String.valueOf(entry[0]);
            if (isSkipped(name)) {
                LOG.info("Skipping recipe map {}", name);
                continue;
            }
            for (Object recipe : (Collection<?>) entry[1]) {
                if (!done.add(recipe)) continue;
                if (setDuration(recipe)) changed++;
            }
        }
        if (changed == 0) LOG.warn("No GregTech recipes were changed (GregTech missing, or its API changed).");
        else LOG.info("Set {} GregTech recipes to {} tick(s)", changed, targetTicks);
    }

    private boolean isSkipped(String mapName) {
        String lower = mapName.toLowerCase(Locale.ROOT);
        for (String s : skipMapsContaining) {
            if (!s.isEmpty() && lower.contains(s.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private boolean setDuration(Object recipe) {
        try {
            Field f = recipe.getClass()
                .getField("mDuration");
            int current = f.getInt(recipe);
            if (current <= targetTicks) return false;
            f.setInt(recipe, targetTicks);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** @return list of {mapName, Collection of recipes} */
    private List<Object[]> collectRecipeMaps() {
        List<Object[]> out = new ArrayList<Object[]>();
        // Newer GTNH: gregtech.api.recipe.RecipeMap.ALL_RECIPE_MAPS (name -> map) + getAllRecipes()
        try {
            Class<?> mapClass = Class.forName("gregtech.api.recipe.RecipeMap");
            Map<?, ?> maps = (Map<?, ?>) mapClass.getField("ALL_RECIPE_MAPS")
                .get(null);
            Method getAll = mapClass.getMethod("getAllRecipes");
            for (Map.Entry<?, ?> e : maps.entrySet()) {
                Collection<?> col = (Collection<?>) getAll.invoke(e.getValue());
                if (col != null) out.add(new Object[] { e.getKey(), col });
            }
            return out;
        } catch (ClassNotFoundException e) {
            // fall through to legacy
        } catch (Throwable t) {
            LOG.warn("New-style GregTech recipe lookup failed, trying legacy", t);
        }
        // Older GTNH: GT_Recipe$GT_Recipe_Map.sMappings, each with mUnlocalizedName + mRecipeList
        try {
            Class<?> mapClass = Class.forName("gregtech.api.util.GT_Recipe$GT_Recipe_Map");
            Collection<?> maps = (Collection<?>) mapClass.getField("sMappings")
                .get(null);
            for (Object map : maps) {
                Object name = mapClass.getField("mUnlocalizedName")
                    .get(map);
                Collection<?> col = (Collection<?>) mapClass.getField("mRecipeList")
                    .get(map);
                if (col != null) out.add(new Object[] { name, col });
            }
        } catch (ClassNotFoundException e) {
            // GregTech not installed
        } catch (Throwable t) {
            LOG.warn("Legacy GregTech recipe lookup failed", t);
        }
        return out;
    }
}

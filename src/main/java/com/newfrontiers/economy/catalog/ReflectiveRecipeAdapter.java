// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * Reflective adapters for mod processing/multi-output recipes (Create 6.0.10
 * {@code ProcessingRecipe#getRollableResults} and generic {@code getResults} recipes).
 *
 * <p>No compile-time dependency on Create or any mod class is introduced. Each output stack,
 * fixed count and optional chance is read reflectively; stochastic outputs use a conservative
 * effective count scaled by chance (minimum one unit) so recipe valuation never overstates value.</p>
 */
final class ReflectiveRecipeAdapter {
    private ReflectiveRecipeAdapter() {
    }

    static boolean supports(Object recipe) {
        if (recipe == null) {
            return false;
        }
        return noArgMethod(recipe.getClass(), "getRollableResults") != null
                || noArgMethod(recipe.getClass(), "getResults") != null;
    }

    static List<RecipeSnapshot.OutputDef> outputs(Object recipe) throws ReflectiveOperationException {
        List<RecipeSnapshot.OutputDef> outputs = new ArrayList<>();
        Object rollable = invokeIfPresent(recipe, "getRollableResults");
        collect(rollable, outputs);
        if (outputs.isEmpty()) {
            Object results = invokeIfPresent(recipe, "getResults");
            collect(results, outputs);
        }
        return List.copyOf(outputs);
    }

    /** Records one vanilla/single result using the same output bounds as reflective adapters. */
    static void addOutput(ItemStack stack, float chance, List<RecipeSnapshot.OutputDef> outputs)
            throws ReflectiveOperationException {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        float clampedChance;
        if (Float.isNaN(chance) || chance <= 0F) {
            return;
        } else if (chance >= 1F) {
            clampedChance = 1F;
        } else {
            clampedChance = chance;
        }
        int stackCount = Math.max(1, Math.min(1000, stack.getCount()));
        int count = clampedChance >= 1F
                ? stackCount
                : Math.max(1, Math.min(1000, (int) Math.floor(stackCount * (double) clampedChance)));
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null) {
            throw new ReflectiveOperationException("unregistered recipe output item");
        }
        outputs.add(new RecipeSnapshot.OutputDef(id, count));
    }

    private static void collect(Object raw, List<RecipeSnapshot.OutputDef> outputs)
            throws ReflectiveOperationException {
        if (raw == null) {
            return;
        }
        if (raw instanceof Iterable<?> iterable) {
            for (Object entry : iterable) {
                collectOne(entry, outputs);
            }
        } else if (raw instanceof Object[] array) {
            for (Object entry : array) {
                collectOne(entry, outputs);
            }
        } else {
            throw new ReflectiveOperationException("unsupported recipe output collection: "
                    + raw.getClass().getSimpleName());
        }
    }

    private static void collectOne(Object raw, List<RecipeSnapshot.OutputDef> outputs)
            throws ReflectiveOperationException {
        if (raw == null) {
            return;
        }
        ItemStack stack;
        if (raw instanceof ItemStack directStack) {
            stack = directStack;
        } else {
            Object stackValue = invokeIfPresent(raw, "getStack");
            if (stackValue instanceof ItemStack methodStack) {
                stack = methodStack;
            } else {
                Object fieldValue = readFieldIfPresent(raw, "stack");
                if (!(fieldValue instanceof ItemStack fieldStack)) {
                    throw new ReflectiveOperationException("unsupported recipe output type: "
                            + raw.getClass().getSimpleName());
                }
                stack = fieldStack;
            }
        }
        float chance = 1F;
        Object chanceValue = invokeIfPresent(raw, "getChance");
        if (chanceValue == null) {
            chanceValue = readFieldIfPresent(raw, "chance");
        }
        if (chanceValue instanceof Number number) {
            chance = number.floatValue();
        }
        addOutput(stack, chance, outputs);
    }

    private static Object invokeIfPresent(Object target, String name) throws ReflectiveOperationException {
        if (target == null) {
            return null;
        }
        Method method = noArgMethod(target.getClass(), name);
        if (method == null) {
            return null;
        }
        try {
            return method.invoke(target);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new ReflectiveOperationException(cause.getClass().getSimpleName() + ": "
                    + cause.getMessage(), cause);
        } catch (IllegalAccessException | IllegalArgumentException e) {
            throw new ReflectiveOperationException(e);
        }
    }

    private static Method noArgMethod(Class<?> type, String name) {
        try {
            return type.getMethod(name);
        } catch (NoSuchMethodException | SecurityException ignored) {
            return null;
        }
    }

    private static Object readFieldIfPresent(Object target, String name) {
        Class<?> cursor = target.getClass();
        while (cursor != null) {
            try {
                Field field = cursor.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                cursor = cursor.getSuperclass();
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                return null;
            }
        }
        return null;
    }
}

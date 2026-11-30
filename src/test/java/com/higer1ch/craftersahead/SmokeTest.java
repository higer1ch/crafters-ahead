package com.higer1ch.craftersahead;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Проверка, что тесты вообще запускаются и игра (реестры предметов) поднялась. */
class SmokeTest
{
    @Test
    void registriesAreLoaded()
    {
        final ItemStack stack = new ItemStack(Items.OAK_PLANKS, 5);
        assertFalse(stack.isEmpty());
        assertEquals(5, stack.getCount());
    }
}

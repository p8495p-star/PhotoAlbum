package ru.mailcloud.web;

import androidx.work.NetworkType;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DuplicateNetworkPolicyTest {
    @Test
    public void defaultsToUnmeteredAndAllowsConnectedWhenEnabled() {
        assertEquals(NetworkType.UNMETERED,
                DuplicateNetworkPolicy.requiredNetworkType(false));
        assertEquals(NetworkType.CONNECTED,
                DuplicateNetworkPolicy.requiredNetworkType(true));
    }

    @Test
    public void describesTheSelectedPolicyClearly() {
        assertEquals("только Wi-Fi", DuplicateNetworkPolicy.menuLabel(false));
        assertEquals("мобильный интернет разрешён", DuplicateNetworkPolicy.menuLabel(true));
        assertEquals("только Wi-Fi без тарификации", DuplicateNetworkPolicy.statusLabel(false));
        assertEquals(true,
                DuplicateNetworkPolicy.statusLabel(true).contains("возможен расход трафика"));
    }
}

package com.ragagent.channel.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 会话绑定的存储形态：旧键（只有渠道）仍可解析，新键带客户段。
 */
class SessionBindingTest {

    @Test
    void anonymousBindingStoresOnlyChannel() {
        var binding = new EmbedTokenStore.SessionBinding("ch-1", "");

        assertFalse(binding.hasCustomer());
        assertEquals("ch-1", binding.toStorageValue());
    }

    @Test
    void customerBindingStoresBothSegments() {
        var binding = new EmbedTokenStore.SessionBinding("ch-1", "cus-1");

        assertTrue(binding.hasCustomer());
        assertEquals("ch-1|cus-1", binding.toStorageValue());
        assertEquals(binding, EmbedTokenStore.SessionBinding.parse(binding.toStorageValue()));
    }

    @Test
    void parsesLegacyAndMalformedValues() {
        assertEquals(new EmbedTokenStore.SessionBinding("ch-1", ""),
                EmbedTokenStore.SessionBinding.parse("ch-1"));
        assertEquals(new EmbedTokenStore.SessionBinding("ch-1", "cus-1"),
                EmbedTokenStore.SessionBinding.parse(" ch-1|cus-1 "));
        assertNull(EmbedTokenStore.SessionBinding.parse(null));
        assertNull(EmbedTokenStore.SessionBinding.parse("  "));
    }
}

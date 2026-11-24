package com.ragagent.customer.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 管理面标识脱敏：只留尾部 4 位，且不泄露前缀结构。
 */
class CustomerAdminServiceTest {

    @Test
    void masksAllButTail() {
        assertThat(CustomerAdminService.mask("7:host-user-1234")).isEqualTo("***1234");
        assertThat(CustomerAdminService.mask("abc12345")).isEqualTo("***2345");
    }

    @Test
    void shortAndEmptyIdentifiersNeverLeak() {
        assertThat(CustomerAdminService.mask("abc")).isEqualTo("***");
        assertThat(CustomerAdminService.mask("abcd")).isEqualTo("***");
        assertThat(CustomerAdminService.mask("")).isEmpty();
        assertThat(CustomerAdminService.mask(null)).isEmpty();
    }
}

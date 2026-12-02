package com.ragagent.framework.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import org.junit.jupiter.api.Test;

/**
 * {@link IdCodec} 的边界语义：正十进制整数、空串可选、非法一律 400/1001001031。
 */
class IdCodecTest {

    @Test
    void parsesPositiveDecimalIntegers() {
        assertEquals(1L, IdCodec.required("1", "id"));
        assertEquals(42L, IdCodec.required(" 42 ", "id"));
        assertEquals(Long.MAX_VALUE, IdCodec.required(Long.toString(Long.MAX_VALUE), "id"));
    }

    @Test
    void blankIsOptionalNullButRequiredInvalid() {
        assertNull(IdCodec.optional(null, "id"));
        assertNull(IdCodec.optional("", "id"));
        assertNull(IdCodec.optional("   ", "id"));
        assertInvalid(null);
        assertInvalid("");
        assertInvalid("   ");
    }

    @Test
    void zeroNegativeAndNonNumericAreInvalid() {
        assertInvalid("0");
        assertInvalid("-1");
        assertInvalid("abc");
        assertInvalid("1.5");
        assertInvalid("9223372036854775808");
    }

    @Test
    void optionalParsesNonEmptyAndRejectsInvalid() {
        assertEquals(7L, IdCodec.optional("7", "id"));
        assertInvalidOnOptional("0");
        assertInvalidOnOptional("abc");
    }

    @Test
    void formatsNullAsEmptyStringForJsonCompatibility() {
        assertEquals("", IdCodec.format((Long) null));
        assertEquals("42", IdCodec.format(Long.valueOf(42)));
        assertEquals("42", IdCodec.format(42L));
    }

    private static void assertInvalid(String raw) {
        BizException error = assertThrows(BizException.class, () -> IdCodec.required(raw, "id"));
        assertInvalidCode(error);
    }

    private static void assertInvalidOnOptional(String raw) {
        BizException error = assertThrows(BizException.class, () -> IdCodec.optional(raw, "id"));
        assertInvalidCode(error);
    }

    private static void assertInvalidCode(BizException error) {
        assertEquals(FrameworkCode.INVALID_ID.code(), error.appError().code());
        assertEquals(400, error.appError().httpCode());
        assertEquals("id", error.appError().messageArgs().get(0));
    }
}

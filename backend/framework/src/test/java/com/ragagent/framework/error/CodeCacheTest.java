package com.ragagent.framework.error;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** CodeCache：重复码/非法模块段/未注册码必须 fail-fast；注册幂等。 */
class CodeCacheTest {

    private record TestCode(int code) implements DomainCode {
    }

    @AfterEach
    void cleanup() {
        CodeCache.resetForTests();
    }

    @Test
    void duplicateCodeAcrossOwnersFails() {
        CodeCache.register(CodeCacheTest.class, new TestCode(1001010001));
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> CodeCache.register(String.class, new TestCode(1001010001)));
        assertTrue(ex.getMessage().contains("重复注册"));
    }

    @Test
    void sameOwnerReregistrationIsIdempotent() {
        CodeCache.register(CodeCacheTest.class, new TestCode(1001010002));
        CodeCache.register(CodeCacheTest.class, new TestCode(1001010002));
        assertTrue(CodeCache.isRegistered(1001010002));
    }

    @Test
    void invalidShapesFail() {
        // 非 10 位
        assertThrows(IllegalStateException.class, () -> CodeCache.register(A.class, new TestCode(1001001)));
        // 首位非 1
        assertThrows(IllegalStateException.class, () -> CodeCache.register(B.class, new TestCode(2001010001)));
        // 系统号非 001
        assertThrows(IllegalStateException.class, () -> CodeCache.register(C.class, new TestCode(1002001001)));
        // 模块段不在允许集合（023 未分配）
        assertThrows(IllegalStateException.class, () -> CodeCache.register(D.class, new TestCode(1001023001)));
        // 序号 000
        assertThrows(IllegalStateException.class, () -> CodeCache.register(E.class, new TestCode(1001010000)));
        assertFalse(CodeCache.isRegistered(1001001));
    }

    @Test
    void allowedModuleSegmentsPass() {
        // 1 + 001(系统) + 010(knowledge)/022(agent-engine)/030(customer)/033(handoff) + 001(序号)
        CodeCache.register(CodeCacheTest.class, new TestCode(1001010001), new TestCode(1001022001),
                new TestCode(1001030001), new TestCode(1001033001));
        assertTrue(CodeCache.isRegistered(1001010001));
        assertTrue(CodeCache.isRegistered(1001022001));
        assertTrue(CodeCache.isRegistered(1001030001));
        assertTrue(CodeCache.isRegistered(1001033001));
        assertEquals(java.util.List.of(1001010001, 1001022001, 1001030001, 1001033001),
                CodeCache.registeredCodes());
    }

    @Test
    void unregisteredCodeFails() {
        assertThrows(IllegalStateException.class, () -> CodeCache.requireRegistered(1999999999));
    }

    // 占位宿主类（register 的 owner 只取类名）
    private static class A {
    }

    private static class B {
    }

    private static class C {
    }

    private static class D {
    }

    private static class E {
    }
}

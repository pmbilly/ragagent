package com.ragagent.fixtures;

import com.ragagent.agentengine.fixtures.ContractJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Assertions;

/**
 * 契约金片对比的<b>共享基建</b>——读夹具、掩码、断言、重录四件套的唯一入口。
 *
 * <h2>单一开关</h2>
 * {@code -Dcontract.refresh=true}（等价的 {@code all} 也接受）重录全部金片：
 * 所有契约测试的比对都必须经本类，禁止再在测试类里维护第二套 {@code REFRESH_FIXTURES}。
 * 重录写的是<b>掩码后的实际响应</b>；掩码本身是否先做语义归一由各域决定
 * （布局保留型掩码写回原布局，归一行掩码写回单行排序 JSON）。
 *
 * <h2>对比语义</h2>
 * 两侧统一走 {@link ContractJson#deep}（键排序 + 数字归一 + 时间归 UTC + 字符串内嵌
 * JSON 递归归一）+ {@link String#strip()}（夹具文件的尾随换行是编辑器产物，不是内容）。
 * 非 JSON 文本（纯字符串错误体、SSE 帧）deep 原样返回，等值断言照旧成立。
 *
 * <h2>掩码</h2>
 * uuid/时间戳等动态值的掩码正则因域而异，由调用方以 {@code mask} 函数传入
 * （golden 侧与 actual 侧走同一函数，本类不持有域知识）。
 */
public final class GoldenContract {

    /** 共享重录开关：{@code -Dcontract.refresh=true|all}。 */
    public static final boolean REFRESH = refreshRequested();

    private GoldenContract() {
    }

    private static boolean refreshRequested() {
        String value = System.getProperty("contract.refresh", "");
        return "true".equalsIgnoreCase(value) || "all".equalsIgnoreCase(value);
    }

    /** 读金片源文件并做语义归一（非 JSON 原样返回）。 */
    public static String text(String name) throws IOException {
        return ContractJson.semantic(Files.readString(ContractPaths.resolve(name), StandardCharsets.UTF_8));
    }

    /** 不做掩码的比较（{@link #REFRESH} 时按实际响应重录）。 */
    public static void check(String name, String actual) throws Exception {
        assertEquals("src/test/resources/contracts", name, UnaryOperator.identity(), actual);
    }

    /** 掩码后比较（{@link #REFRESH} 时按掩码后的实际响应重录）。 */
    public static void check(String name, UnaryOperator<String> mask, String actual) throws Exception {
        assertEquals("src/test/resources/contracts", name, mask, actual);
    }

    /** 带断言消息的掩码比较。 */
    public static void check(String name, UnaryOperator<String> mask, String actual, String label)
            throws Exception {
        if (REFRESH) {
            check(name, mask, actual);
            return;
        }
        String expected = mask.apply(ContractJson.semantic(
                Files.readString(ContractPaths.resolve(name), StandardCharsets.UTF_8)));
        String expectedDeep = deep(expected).strip();
        String actualDeep = deep(mask.apply(actual)).strip();
        if (!expectedDeep.equals(actualDeep)) {
            Assertions.assertEquals(expectedDeep, actualDeep,
                    () -> label + " | golden mismatch: " + name);
        }
    }

    /**
     * 对比实际响应与金片：两侧先语义归一、再同掩码，{@code deep} 后等值断言；
     * {@link #REFRESH} 开启时改写夹具为掩码后的实际响应原字节（不先归一，便于逐文件 diff）。
     *
     * @param contractsDir 历史参数，仅保留调用点兼容（解析统一走 {@link ContractPaths}）
     * @param name         金片文件名（含扩展名）
     * @param mask         掩码函数（uuid/时间戳 → 占位符；两侧同函数）
     * @param actual       实际响应体原文
     */
    public static void assertEquals(String contractsDir, String name,
            UnaryOperator<String> mask, String actual) throws Exception {
        String maskedActual = mask.apply(actual);
        if (REFRESH) {
            Files.writeString(ContractPaths.resolveForWrite(name), maskedActual + "\n");
            System.out.println("REFRESH " + name);
            return;
        }
        String expected = mask.apply(ContractJson.semantic(
                Files.readString(ContractPaths.resolveIn(contractsDir, name), StandardCharsets.UTF_8)));
        String expectedDeep = deep(expected).strip();
        String actualDeep = deep(mask.apply(actual)).strip();
        // deep 归一后相等（键序差异）→ 通过，不做文本断言
        if (expectedDeep.equals(actualDeep)) {
            return;
        }
        // 归一后仍不等 → 再做 strip 后的文本断言（覆盖 CSV/纯文本等非 JSON 内容；
        // 文本语义就是字节内容，strip 只吸收夹具文件的尾随换行）
        Assertions.assertEquals(expectedDeep, actualDeep,
                () -> "golden mismatch: " + name + "\nexpected: " + expected + "\nactual:   " + maskedActual);
    }

    private static String deep(String text) {
        return ContractJson.deep(text);
    }
}

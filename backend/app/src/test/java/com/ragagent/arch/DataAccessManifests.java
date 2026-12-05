package com.ragagent.arch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * 数据访问治理 Task 0 的共享口径：注解 SQL 抽取、表名解析、清单读取。
 *
 * <p>三条纪律：</p>
 * <ol>
 *   <li><b>注解判定用反射</b>（{@code isAnnotatedWith}），不是文本 grep——{@code UserMapper}
 *       的全限定 {@code @org.apache.ibatis.annotations.Insert} 会让朴素 grep 少计一条（299 vs 298
 *       的差异正是它）。</li>
 *   <li><b>SQL 用注解真实值</b>：编译期常量（例如 {@code SessionMapper.PAGED_FROM_WHERE}）
 *       在注解里已展开，反射拿到的就是执行值。</li>
 *   <li><b>清单是唯一基线</b>：守卫从 {@code scripts/*.json} 读期望值，不把数字硬编码进测试；
 *       迁移一个域就同步收紧一次清单。</li>
 * </ol>
 */
final class DataAccessManifests {

    static final Path REPO = SourceRoots.repoRoot();

    static final String COVERAGE_JSON = "scripts/baselines/data-access-statement-coverage.json";
    static final String OWNERSHIP_JSON = "scripts/baselines/sql-table-ownership.json";
    static final String TENANT_JSON = "scripts/baselines/tenant-sql-exceptions.json";

    static final Set<Class<? extends java.lang.annotation.Annotation>> SQL_ANNOTATIONS = Set.of(
            Select.class, Insert.class, Update.class, Delete.class);

    private static final Pattern FROM_JOIN = Pattern.compile(
            "\\b(?:FROM|JOIN)\\s+(?:public\\.)?([a-z_][a-z0-9_]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern INSERT_INTO = Pattern.compile(
            "\\bINSERT\\s+INTO\\s+(?:public\\.)?([a-z_][a-z0-9_]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern UPDATE_TABLE = Pattern.compile(
            "\\bUPDATE\\s+(?:public\\.)?([a-z_][a-z0-9_]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DELETE_FROM = Pattern.compile(
            "\\bDELETE\\s+FROM\\s+(?:public\\.)?([a-z_][a-z0-9_]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern MERGE_INTO = Pattern.compile(
            "\\bMERGE\\s+INTO\\s+(?:public\\.)?([a-z_][a-z0-9_]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TENANT_ID = Pattern.compile("\\btenant_id\\b", Pattern.CASE_INSENSITIVE);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private DataAccessManifests() {
    }

    /** 一条注解 SQL 语句的抽取结果。 */
    record AnnotatedStatement(String id, String domain, String sql, Set<String> tables, boolean tenantCondition) {
    }

    static JsonNode readJson(String repoRelativePath) {
        try {
            return MAPPER.readTree(REPO.resolve(repoRelativePath).toFile());
        } catch (IOException e) {
            throw new UncheckedIOException("读取清单失败：" + repoRelativePath, e);
        }
    }

    /** 后端主码里全部注解 SQL（反射判定；全限定注解同样命中）。 */
    static List<AnnotatedStatement> annotatedStatements() {
        return StatementsHolder.STATEMENTS;
    }

    private static List<AnnotatedStatement> collectAnnotatedStatements() {
        List<AnnotatedStatement> out = new ArrayList<>();
        for (JavaClass clazz : ArchitectureRulesTest.MAIN) {
            for (JavaMethod method : clazz.getMethods()) {
                if (!method.getOwner().equals(clazz)) {
                    continue; // 继承方法只按声明类计一次
                }
                String sql = annotationSql(method);
                if (sql == null) {
                    continue;
                }
                out.add(new AnnotatedStatement(
                        clazz.getName() + "#" + method.getName(),
                        domainOf(clazz.getPackageName()),
                        sql,
                        tablesOf(sql),
                        TENANT_ID.matcher(sql).find()));
            }
        }
        return out;
    }

    private static final class StatementsHolder {
        private static final List<AnnotatedStatement> STATEMENTS = collectAnnotatedStatements();
    }

    /** 方法上的 SQL 注解值；一个方法没有 SQL 注解时返回 null。 */
    static String annotationSql(JavaMethod method) {
        for (Class<? extends java.lang.annotation.Annotation> type : SQL_ANNOTATIONS) {
            if (method.isAnnotatedWith(type)) {
                return switch (type.getSimpleName()) {
                    case "Select" -> String.join(" ", method.getAnnotationOfType(Select.class).value());
                    case "Insert" -> String.join(" ", method.getAnnotationOfType(Insert.class).value());
                    case "Update" -> String.join(" ", method.getAnnotationOfType(Update.class).value());
                    case "Delete" -> String.join(" ", method.getAnnotationOfType(Delete.class).value());
                    default -> null;
                };
            }
        }
        return null;
    }

    /** SQL 里出现的物理表（只保留表属主清单认识的表，避免把 CTE/别名当表）。 */
    static Set<String> tablesOf(String sql) {
        Set<String> found = new TreeSet<>();
        Set<String> known = tableOwners().keySet();
        for (Pattern pattern : List.of(FROM_JOIN, INSERT_INTO, UPDATE_TABLE, DELETE_FROM, MERGE_INTO)) {
            Matcher m = pattern.matcher(sql);
            while (m.find()) {
                String table = m.group(1).toLowerCase(Locale.ROOT);
                if (known.contains(table)) {
                    found.add(table);
                }
            }
        }
        return found;
    }

    /** 表 → 属主域（从 sql-table-ownership.json 读取，进程内缓存）。 */
    static Map<String, String> tableOwners() {
        return OwnersHolder.OWNERS;
    }

    private static Map<String, String> loadTableOwners() {
        JsonNode ownership = readJson(OWNERSHIP_JSON);
        Map<String, String> owners = new TreeMap<>();
        ownership.path("owners").fields().forEachRemaining(entry -> {
            for (JsonNode table : entry.getValue()) {
                owners.put(table.asText(), entry.getKey());
            }
        });
        return owners;
    }

    private static final class OwnersHolder {
        private static final Map<String, String> OWNERS = loadTableOwners();
    }

    /** 包名 → 域（com.ragagent.<domain>...）；非域包返回原第三段。 */
    static String domainOf(String packageName) {
        String[] parts = packageName.split("\\.");
        return parts.length >= 3 && "com".equals(parts[0]) && "ragagent".equals(parts[1]) ? parts[2] : "?";
    }

    /** 去掉 Java 块注释与整行 {@code //} 注释；字符串与行内 URL 不受影响。 */
    static String stripComments(String text) {
        return text.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^\\s*//[^\\n]*", "");
    }

    /** Java 字符串字面量（含 text block）内容抽取。 */
    static List<String> literals(String text) {
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            if (text.startsWith("\"\"\"", i)) {
                int end = text.indexOf("\"\"\"", i + 3);
                if (end < 0) {
                    return out;
                }
                out.add(text.substring(i + 3, end));
                i = end + 3;
            } else if (text.charAt(i) == '"') {
                StringBuilder buf = new StringBuilder();
                int j = i + 1;
                while (j < text.length()) {
                    char c = text.charAt(j);
                    if (c == '\\' && j + 1 < text.length()) {
                        buf.append(text, j, j + 2);
                        j += 2;
                        continue;
                    }
                    if (c == '"') {
                        break;
                    }
                    buf.append(c);
                    j++;
                }
                out.add(buf.toString());
                i = j + 1;
            } else {
                i++;
            }
        }
        return out;
    }

    /** 文件文本里的 SQL 字面量 → 物理表集合。 */
    static Set<String> tablesInFile(Path file) {
        try {
            Set<String> tables = new TreeSet<>();
            for (String literal : literals(stripComments(Files.readString(file)))) {
                tables.addAll(tablesOf(literal));
            }
            return tables;
        } catch (IOException e) {
            throw new UncheckedIOException("读取源码失败：" + file, e);
        }
    }

    /** 仓库内全部 Repository 源文件（路径按清单口径的相对路径）。 */
    static List<Path> repositoryFiles() {
        List<Path> files = new ArrayList<>();
        for (Path root : SourceRoots.backend("main")) {
            Path domainRoot = root.resolve("com/ragagent");
            if (!Files.isDirectory(domainRoot)) {
                continue;
            }
            try (var stream = Files.walk(domainRoot)) {
                stream.filter(path -> path.toString().endsWith(".java"))
                        .filter(path -> path.getParent() != null
                                && path.getParent().getFileName().toString().equals("repository"))
                        .forEach(files::add);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return files;
    }

    static String relativeToRepo(Path file) {
        return REPO.relativize(file.toAbsolutePath().normalize()).toString();
    }

    /** 全部 XML Mapper（Task 1 起非空；Task 0 允许零文件，探针另测解析器）。 */
    static List<Path> mapperXmlFiles() {
        Path dir = REPO.resolve("backend/app/src/main/resources/mapper");
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (var stream = Files.walk(dir)) {
            return stream.filter(path -> path.toString().endsWith(".xml")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 源码目录（主码）的 Java 文件。 */
    static List<Path> mainJavaFiles() {
        List<Path> files = new ArrayList<>();
        for (Path root : SourceRoots.backend("main")) {
            try (var stream = Files.walk(root)) {
                stream.filter(path -> path.toString().endsWith(".java")).forEach(files::add);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return files;
    }

    /** 注解 SQL 的语句集合（去重、稳定序）。 */
    static Set<String> annotatedStatementIds() {
        Set<String> ids = new LinkedHashSet<>();
        for (AnnotatedStatement statement : annotatedStatements()) {
            ids.add(statement.id());
        }
        return ids;
    }

    // ── XML Mapper 解析（Task 1 起使用；Task 0 由探针覆盖解析器本身） ─────────

    /** 解析单个 XML Mapper 文本：全限定 statement id → 展开 {@code <include>} 后的 SQL 文本。 */
    static Map<String, String> xmlStatements(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(false);
            factory.setIgnoringComments(true);
            // Mapper 的 DOCTYPE 指向 mybatis.org：不联外网也能解析（CI/断网环境不因 DTD 漂红）
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setFeature("http://xml.org/sax/features/validation", false);
            Document doc = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            Element root = doc.getDocumentElement();
            String namespace = root.getAttribute("namespace");

            Map<String, Element> fragments = new HashMap<>();
            NodeList sqlNodes = root.getElementsByTagName("sql");
            for (int i = 0; i < sqlNodes.getLength(); i++) {
                Element fragment = (Element) sqlNodes.item(i);
                String id = fragment.getAttribute("id");
                fragments.put(id, fragment);
                if (!namespace.isBlank()) {
                    fragments.put(namespace + "." + id, fragment);
                }
            }

            Map<String, String> statements = new TreeMap<>();
            for (String tag : List.of("select", "insert", "update", "delete")) {
                NodeList nodes = root.getElementsByTagName(tag);
                for (int i = 0; i < nodes.getLength(); i++) {
                    Element statement = (Element) nodes.item(i);
                    String id = statement.getAttribute("id");
                    statements.put(namespace + "." + id, render(statement, fragments, namespace, 0));
                }
            }
            return statements;
        } catch (Exception e) {
            throw new IllegalStateException("Mapper XML 解析失败（Task 1 起由 MapperXmlContractTest 用真实 MyBatis 配置兜底）", e);
        }
    }

    static Map<String, String> xmlStatements(Path file) {
        try {
            return xmlStatements(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException("读取 Mapper XML 失败：" + file, e);
        }
    }

    private static String render(Element element, Map<String, Element> fragments, String namespace, int depth) {
        if (depth > 8) {
            throw new IllegalStateException("<include> 嵌套过深或成环");
        }
        StringBuilder out = new StringBuilder();
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
                out.append(node.getTextContent());
            } else if (node.getNodeType() == Node.ELEMENT_NODE) {
                Element child = (Element) node;
                if ("include".equals(child.getNodeName())) {
                    String refid = child.getAttribute("refid");
                    Element fragment = fragments.get(refid);
                    if (fragment == null) {
                        fragment = fragments.get(namespace + "." + refid);
                    }
                    if (fragment == null) {
                        throw new IllegalStateException("未解析的 <include refid=\"" + refid + "\">");
                    }
                    out.append(render(fragment, fragments, namespace, depth + 1));
                } else if ("sql".equals(child.getNodeName())) {
                    continue;
                } else {
                    out.append(' ').append(render(child, fragments, namespace, depth + 1)).append(' ');
                }
            }
        }
        return out.toString();
    }
}

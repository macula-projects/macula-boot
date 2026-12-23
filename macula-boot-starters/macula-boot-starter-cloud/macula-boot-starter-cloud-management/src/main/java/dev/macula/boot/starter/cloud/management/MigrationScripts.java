/*
 * Copyright (c) 2026 Macula
 * macula.dev, China
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.macula.boot.starter.cloud.management;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.system.ApplicationHome;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipFile;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * 当前应用制品中的 Flyway SQL 清单及按摘要选择的单个原文。仅供查看，不能作为执行凭据。
 *
 * @param files 直接位于本应用 db/migration 下的标准迁移文件
 * @param sql 仅在按摘要查询时返回的 UTF-8 原文
 * @author Macula
 * @since 6.1.0
 */
public record MigrationScripts(List<Entry> files, @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String sql) {
    public static final String LIST = "list";
    private static final String LOCATION = "BOOT-INF/classes/db/migration/";
    private static final Pattern NAME = Pattern.compile("(?:[BV][0-9]+(?:[._][0-9]+)*|R)__[a-zA-Z0-9_-]{1,150}\\.sql");
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    private static final int MAX_FILES = 512;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_TOTAL = 16 * 1024 * 1024;

    /** 发送和接收时均复核清单边界及正文摘要，禁止将正文拼入异常。 */
    public MigrationScripts {
        files = List.copyOf(files);
        if (files.size() > MAX_FILES || files.stream().mapToLong(Entry::bytes).sum() > MAX_TOTAL
            || files.stream().map(Entry::script).distinct().count() != files.size()) {
            throw new IllegalArgumentException("Invalid migration inventory");
        }
        if (sql != null) {
            byte[] raw = sql.getBytes(StandardCharsets.UTF_8);
            String digest = hash(raw);
            if (sql.isBlank() || sql.indexOf('\0') >= 0
                || files.stream().noneMatch(entry -> entry.bytes() == raw.length && entry.sha256().equals(digest))) {
                throw new IllegalArgumentException("Invalid migration content");
            }
        }
    }

    /** 单层标准文件名和原始字节证据。 @since 6.1.0 */
    public record Entry(String script, String sha256, int bytes, @Nullable Integer checksum) {
        /** 旧清单缺少 Flyway 校验和时保留未知状态，不用 SHA-256 代替。 */
        public Entry(String script, String sha256, int bytes) {
            this(script, sha256, bytes, null);
        }

        /** 限制远端返回的文件名、长度和摘要格式。 */
        public Entry {
            if (!accepted(script) || !DIGEST.matcher(sha256).matches() || bytes < 1 || bytes > MAX_BYTES) {
                throw new IllegalArgumentException("Invalid migration entry");
            }
        }
    }

    /** 只接受清单选择器或小写摘要，任何文件路径都不能成为请求参数。 */
    public static boolean validSelector(String selector) {
        return LIST.equals(selector) || selector != null && DIGEST.matcher(selector).matches();
    }

    /** 单文件响应必须恰好匹配请求的原始字节。 */
    public boolean matches(String selector) {
        return sql == null ? LIST.equals(selector) : hash(sql.getBytes(StandardCharsets.UTF_8)).equals(selector);
    }

    /** 从应用启动类定位本制品，避免在整个类路径扫描并误读依赖模块的 SQL。 */
    static Path source(Class<?> application) {
        try {
            var location = application.getProtectionDomain().getCodeSource().getLocation();
            if ("file".equals(location.getProtocol())) {
                return Path.of(location.toURI());
            }
            var archive = new ApplicationHome(application).getSource();
            if (archive != null && archive.isFile()) {
                return archive.toPath();
            }
        } catch (Exception unavailable) {
            // 不向调用端转发本机部署路径。
        }
        throw new IllegalStateException("Unknown application source");
    }

    /** 同一轮扫描产生清单和可选正文，目录不存在表示本服务没有标准迁移。 */
    static MigrationScripts read(Path source, String selector) {
        if (!validSelector(selector)) {
            throw new IllegalArgumentException("Invalid migration selector");
        }
        var inventory = new Inventory(selector);
        try {
            if (Files.isDirectory(source, NOFOLLOW_LINKS)) {
                inventory.classes(source);
            } else if (Files.isRegularFile(source, NOFOLLOW_LINKS)) {
                inventory.archive(source);
            } else {
                throw new IllegalStateException("Unknown application source");
            }
            inventory.files.sort(Comparator.comparing(Entry::script));
            var result = new MigrationScripts(inventory.files, inventory.sql);
            if (!result.matches(selector)) {
                throw new IllegalStateException("Migration content changed");
            }
            return result;
        } catch (IOException failure) {
            throw new IllegalStateException("Migration files unavailable");
        }
    }

    /** 仅允许标准版本、基线和可重复 SQL，排除回调、子目录和非 SQL 资源。 */
    private static boolean accepted(String name) {
        return name.length() <= 200 && NAME.matcher(name).matches();
    }

    /** 使用原始字节，避免改写换行或编码。 */
    private static String hash(byte[] raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }

    /** 与 Flyway 默认 UTF-8 SQL 校验一致，忽略起始 BOM 和行分隔符。仅用于历史对照，原文仍校验 SHA-256。 */
    private static int checksum(String text) {
        var crc = new CRC32();
        String content = text.startsWith("\uFEFF") ? text.substring(1) : text;
        content.lines().forEach(line -> crc.update(line.getBytes(StandardCharsets.UTF_8)));
        return (int) crc.getValue();
    }

    /** 单次读取的大小预算和临时清单，实例不缓存 SQL。 @since 6.1.0 */
    private static final class Inventory {
        private final String selector;
        private final List<Entry> files = new ArrayList<>();
        private int remaining = MAX_TOTAL;
        private String sql;

        /** 摘要仅用于选择内容，不参与文件路径构造。 */
        private Inventory(String selector) {
            this.selector = selector;
        }

        /** 仅检查 Spring Boot 应用自身的 classes 层，不解开嵌套依赖。 */
        private void archive(Path path) throws IOException {
            try (var jar = new ZipFile(path.toFile())) {
                var entries = jar.entries();
                while (entries.hasMoreElements()) {
                    var entry = entries.nextElement();
                    if (entry.getName().startsWith(LOCATION)) {
                        String name = entry.getName().substring(LOCATION.length());
                        if (accepted(name)) {
                            try (var input = jar.getInputStream(entry)) {
                                add(name, input);
                            }
                        }
                    }
                }
            }
        }

        /** IDE 启动时限定到当前应用编译目录，逐层拒绝链接。 */
        private void classes(Path root) throws IOException {
            Path db = root.resolve("db");
            Path directory = db.resolve("migration");
            if (Files.isSymbolicLink(db) || Files.isSymbolicLink(directory)) {
                throw new IOException();
            }
            if (Files.notExists(directory, NOFOLLOW_LINKS)) {
                return;
            }
            try (var paths = Files.newDirectoryStream(directory)) {
                for (Path path : paths) {
                    String name = path.getFileName().toString();
                    if (accepted(name)) {
                        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) {
                            throw new IOException();
                        }
                        try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
                            add(name, input);
                        }
                    }
                }
            }
        }

        /** 限制解压后实际字节数，超限或编码不合法时整次读取失败。 */
        private void add(String name, InputStream input) throws IOException {
            int limit = Math.min(MAX_BYTES, remaining);
            byte[] bytes = input.readNBytes(limit + 1);
            if (files.size() >= MAX_FILES || bytes.length > limit) {
                throw new IOException();
            }
            remaining -= bytes.length;
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (text.isBlank() || text.indexOf('\0') >= 0) {
                throw new IOException();
            }
            String digest = hash(bytes);
            files.add(new Entry(name, digest, bytes.length, checksum(text)));
            if (selector.equals(digest)) {
                sql = text;
            }
        }
    }

    /** 禁止日志输出 SQL 或目录清单。 */
    @Override
    public String toString() {
        return "MigrationScripts[redacted]";
    }
}

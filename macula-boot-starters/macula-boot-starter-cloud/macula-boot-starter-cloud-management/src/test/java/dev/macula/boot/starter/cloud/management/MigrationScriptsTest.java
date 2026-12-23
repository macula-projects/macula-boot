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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证实例只读自己的标准迁移资源，目录和正文均有界。
 *
 * @author Macula
 * @since 6.1.0
 */
class MigrationScriptsTest {
    private static final String ROOT = "BOOT-INF/classes/db/migration/";
    private static final String NAME = "V1__orders.sql";
    private static final String SQL = "-- 测试\r\nCREATE TABLE orders(id INT);\r\n";

    /** 构造含非应用资源的可执行包目录结构。 */
    private Path jar(Path dir, Map<String, String> files) throws IOException {
        Path path = dir.resolve("service.jar");
        try (var out = new ZipOutputStream(Files.newOutputStream(path))) {
            for (var file : files.entrySet()) {
                out.putNextEntry(new ZipEntry(file.getKey()));
                out.write(file.getValue().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return path;
    }

    /** 清单不含正文，单文件按摘要读取并保留原始换行，不接受路径或其他摘要。 */
    @Test
    void readsOnlyOwnApplicationSql(@TempDir Path dir) throws IOException {
        Path source = jar(dir, Map.of(ROOT + NAME, SQL, ROOT + "R__seed.sql", "SELECT 1;",
            ROOT + "B0__base.sql", "SELECT 2;", "BOOT-INF/lib/dependency.jar", "private",
            "db/migration/V2__other.sql", "private", ROOT + "nested/V3__other.sql", "private",
            ROOT + "beforeMigrate.sql", "private", ROOT + "V1__orders.sql.conf", "private"));
        var list = MigrationScripts.read(source, MigrationScripts.LIST);
        assertThat(list.sql()).isNull();
        assertThat(list.files()).extracting(MigrationScripts.Entry::script)
            .containsExactly("B0__base.sql", "R__seed.sql", NAME);
        String hash = list.files().get(2).sha256();
        var preview = MigrationScripts.read(source, hash);
        assertThat(preview.sql()).isEqualTo(SQL);
        assertThat(preview.toString()).doesNotContain("CREATE TABLE");
        assertThatThrownBy(() -> MigrationScripts.read(source, "../application.yml")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MigrationScripts.read(source, "a".repeat(64))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new MigrationScripts(list.files(), "altered")).isInstanceOf(IllegalArgumentException.class);
    }

    /** 不同编码标记与换行保留不同的原文摘要，但 Flyway 历史校验应一致。 */
    @Test
    void comparesFlywayChecksumsSeparatelyFromRawDigests(@TempDir Path dir) throws IOException {
        Path source = jar(dir, Map.of(ROOT + NAME, "\uFEFF测试\r\nabc\n", ROOT + "R__seed.sql", "测试\nabc"));
        var entries = MigrationScripts.read(source, MigrationScripts.LIST).files();
        assertThat(entries.get(0).checksum()).isEqualTo((int) 4089025258L).isEqualTo(entries.get(1).checksum());
        assertThat(entries.get(0).sha256()).isNotEqualTo(entries.get(1).sha256());
    }

    /** IDE 启动只读本应用输出目录，拒绝符号链接及过大文件。 */
    @Test
    void rejectsLinksAndOversizeFiles(@TempDir Path root) throws IOException {
        assertThat(MigrationScripts.read(root, MigrationScripts.LIST).files()).isEmpty();
        Path directory = Files.createDirectories(root.resolve("db/migration"));
        Path file = Files.writeString(directory.resolve(NAME), SQL);
        assertThat(MigrationScripts.read(root, MigrationScripts.LIST).files()).hasSize(1);
        Files.writeString(file, "x".repeat(2 * 1024 * 1024 + 1));
        assertThatThrownBy(() -> MigrationScripts.read(root, MigrationScripts.LIST)).isInstanceOf(IllegalStateException.class);
        Files.delete(file);
        Files.createSymbolicLink(file, Files.writeString(root.resolve("outside"), SQL));
        assertThatThrownBy(() -> MigrationScripts.read(root, MigrationScripts.LIST)).isInstanceOf(IllegalStateException.class);
    }
}

package com.ragagent.storage.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class StorageObjectsTest {

    @Test
    void uniqueExportNamePreservesBaseAndAppendsNumericSuffix() {
        assertThat(StorageObjects.uniqueExportName("cover-7k3m9q2vx4b8.jpg"))
                .matches("cover-7k3m9q2vx4b8_\\d+\\.jpg");
        assertThat(StorageObjects.uniqueExportName("video-a1b2c3d4e5f6.mp4"))
                .matches("video-a1b2c3d4e5f6_\\d+\\.mp4");
    }

    @Test
    void uniqueExportNameTreatsPathAsBasenameAndRejectsEmpty() {
        // 与 safeFileName 同口径：目录部分丢弃（skill 归档/FAQ 导出依赖这一行为）
        assertThat(StorageObjects.uniqueExportName("../x.jpg")).matches("x_\\d+\\.jpg");
        assertThatThrownBy(() -> StorageObjects.uniqueExportName(""))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

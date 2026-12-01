package com.ragagent.knowledge.service.image;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MediaExportNamesTest {

    @Test
    void baseUsesRolePrefixAndRandomAsciiKey() {
        String cover = MediaExportNames.base(MediaExportNames.COVER, "jpg");

        assertThat(cover).matches("cover-[0-9a-z]{12}\\.jpg");
        assertThat(cover).doesNotContain("a9dab9c1-89a3-49cc-9324-538f8bf68a8a");
    }

    @Test
    void baseKeepsNoDotWhenExtensionIsMissing() {
        assertThat(MediaExportNames.base(MediaExportNames.VIDEO, ""))
                .matches("video-[0-9a-z]{12}");
        assertThat(MediaExportNames.base(MediaExportNames.AUDIO, ".mp3"))
                .matches("audio-[0-9a-z]{12}\\.mp3");
    }

    @Test
    void randomKeysDifferAcrossWrites() {
        assertThat(MediaExportNames.base(MediaExportNames.IMAGE, "png"))
                .isNotEqualTo(MediaExportNames.base(MediaExportNames.IMAGE, "png"));
    }

    @Test
    void extensionOfIgnoresDirectoriesAndTrailingDots() {
        assertThat(MediaExportNames.extensionOf("a/b/report.PNG")).isEqualTo("png");
        assertThat(MediaExportNames.extensionOf("no-extension")).isEmpty();
        assertThat(MediaExportNames.extensionOf("weird.")).isEmpty();
        assertThat(MediaExportNames.extensionOf(null)).isEmpty();
    }
}

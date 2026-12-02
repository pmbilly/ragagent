package com.ragagent.knowledge.task.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.knowledge.domain.Knowledge;
import org.junit.jupiter.api.Test;

class KnowledgeTextExtractorImageInfoTest {

    @Test
    void imageDocumentGetsFileAndImageInfoBelowImageLine() {
        Knowledge k = new Knowledge();
        k.setFileType("jpg");
        k.setFileName("1-1.jpg");
        String markdown = "# 1-1.jpg\n\n![1-1.jpg](local://2/exports/abc_123.jpg)\n\n## image text\n\n运动优雅";

        String out = KnowledgeTextExtractor.withImageInfo(k, markdown);

        assertThat(out).contains("![1-1.jpg](local://2/exports/abc_123.jpg)\n\n- file: 1-1.jpg\n"
                + "- image: local://2/exports/abc_123.jpg\n\n## image text");
        assertThat(out.indexOf("- image:")).isGreaterThan(out.indexOf("![1-1.jpg]"));
    }

    @Test
    void providerRefsAreIncluded() {
        Knowledge k = new Knowledge();
        k.setFileType("png");
        k.setFileName("a.png");
        String markdown = "# a.png\n\n![a](minio://bucket/2/exports/a.png)";

        assertThat(KnowledgeTextExtractor.withImageInfo(k, markdown))
                .contains("- image: minio://bucket/2/exports/a.png");
    }

    @Test
    void nonImageNoRefAndAlreadyTaggedStayUntouched() {
        Knowledge pdf = new Knowledge();
        pdf.setFileType("pdf");
        pdf.setFileName("a.pdf");
        String embedded = "![a](local://2/exports/a.jpg)";
        assertThat(KnowledgeTextExtractor.withImageInfo(pdf, embedded)).isEqualTo(embedded);

        Knowledge image = new Knowledge();
        image.setFileType("jpg");
        image.setFileName("a.jpg");
        assertThat(KnowledgeTextExtractor.withImageInfo(image, "no image link")).isEqualTo("no image link");

        String tagged = "# a\n\n![a](local://2/exports/a.jpg)\n\n- file: a.jpg\n- image: local://2/exports/a.jpg";
        assertThat(KnowledgeTextExtractor.withImageInfo(image, tagged)).isEqualTo(tagged);
    }
}

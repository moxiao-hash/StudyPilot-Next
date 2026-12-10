package com.moxiao.studypilot.courseimport;

import com.moxiao.studypilot.courseimport.CourseImportDtos.AiContentRequest;
import com.moxiao.studypilot.courseimport.CourseImportDtos.AiContentResponse;
import com.moxiao.studypilot.courseimport.CourseImportDtos.Source;
import com.moxiao.studypilot.roadmap.domain.ContentGenerationStatus;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapNodeEntity;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CourseLectureGeneratorTest {
    @Test
    void sendsOnlySelectedSourcesReferencedByTheNode() {
        CourseImportAiClient ai = mock(CourseImportAiClient.class);
        when(ai.generate(any())).thenReturn(new AiContentResponse("# Cargo", List.of("sample warning")));
        var generator = new CourseLectureGenerator(ai);
        var row = new RoadmapNodeEntity("node", "template", "stage", "module", "N1", 1, "Cargo",
                "[]", "[]", "[]", "[]", "{\"required\":false}", "[]", 60, 30, "EASY", true);
        row.deferContentGeneration();
        var node = new CourseImportOutline.Node("N1", 1, "Cargo", List.of("Install Cargo"), null, null,
                List.of("Rust"), "EASY", 60, 30, null, List.of("selected", "excluded"));

        assertThat(generator.generate("owner", "space", "Rust", "Basics", row, node, List.of(
                source("selected", "Selected excerpt", true), source("excluded", "Deselected excerpt", false),
                source("other", "Another node's excerpt", true)))).containsExactly("sample warning");
        var request = ArgumentCaptor.forClass(AiContentRequest.class);
        verify(ai).generate(request.capture());
        assertThat(request.getValue().spaceId()).isEqualTo("space");
        assertThat(request.getValue().sourceSnippets()).containsExactly("Selected excerpt");
        assertThat(row.getContentGenerationStatus()).isEqualTo(ContentGenerationStatus.READY);
        assertThat(row.getLectureMarkdown()).isEqualTo("# Cargo");
    }

    private static Source source(String id, String summary, boolean selected) {
        return new Source(id, "WEB", "Reference", "https://example.org", null, null, summary, selected, null);
    }
}

package com.moxiao.studypilot.courseimport;

import com.moxiao.studypilot.roadmap.api.RoadmapNodeResponse.VideoResource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CourseImportOutline(
        @NotBlank @Size(max = 180) String title,
        @Size(max = 2000) String description,
        @NotEmpty List<@NotNull @Valid Stage> stages
) {
    public record Stage(
            @NotBlank @Size(max = 80) String code,
            @Min(1) int order,
            @NotBlank @Size(max = 180) String title,
            @Size(max = 2000) String summary,
            @NotEmpty List<@NotNull @Valid Module> modules
    ) {}

    public record Module(
            @NotBlank @Size(max = 100) String code,
            @Min(1) int order,
            @NotBlank @Size(max = 180) String title,
            @Size(max = 2000) String summary,
            @NotEmpty List<@NotNull @Valid Node> nodes
    ) {}

    public record Node(
            @NotBlank @Size(max = 100) String code,
            @Min(1) int order,
            @NotBlank @Size(max = 180) String title,
            List<@NotBlank String> objectives,
            List<@NotBlank String> highFrequency,
            List<@NotBlank String> commonMistakes,
            List<@NotBlank String> searchKeywords,
            @Pattern(regexp = "EASY|MEDIUM|HARD") String difficulty,
            @Min(0) Integer estimatedMinutes,
            @Min(0) Integer practiceMinutes,
            List<@NotNull VideoResource> videoResources,
            List<@NotBlank String> sourceIds
    ) {
        public Node {
            objectives = orEmpty(objectives);
            highFrequency = orEmpty(highFrequency);
            commonMistakes = orEmpty(commonMistakes);
            searchKeywords = orEmpty(searchKeywords);
            videoResources = orEmpty(videoResources);
            sourceIds = orEmpty(sourceIds);
        }
    }

    private static <T> List<T> orEmpty(List<T> values) {
        return values == null ? List.of() : values;
    }
}

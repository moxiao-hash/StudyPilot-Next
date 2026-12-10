package com.moxiao.studypilot.courseimport;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.moxiao.studypilot.roadmap.api.RoadmapNodeResponse.VideoResource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

final class CourseImportDtos {
    private CourseImportDtos() {}

    enum Status { WAITING_CONFIRMATION, CONFIRMED, FAILED }
    enum SourceMode { SPECIFIED_SOURCES, AUTO_DISCOVERY }

    record PreviewRequest(@Size(max = 36) String spaceId, @NotBlank @Size(max = 200) String topic,
                          @Size(max = 1000) String goal, @Size(max = 20) List<@NotBlank @Size(max = 2048) String> specifiedUrls) {}

    record ConfirmRequest(List<@NotBlank String> selectedSourceIds, @Valid CourseImportOutline outline,
                          Boolean createNewSpaceIfBuiltin) {}

    record Source(String id, String sourceType, String title, String url, String bvid, Integer pageCount,
                  String summary, Boolean selected, String degradedReason) {
        Source withSelection(boolean selection) {
            return new Source(id, sourceType, title, url, bvid, pageCount, summary, selection, degradedReason);
        }
    }

    record PreviewResponse(String importId, String spaceId, Status status, String topic, String goal,
                           SourceMode sourceMode, List<Source> sources, CourseImportOutline outline,
                           List<String> warnings, Instant createdAt, Instant updatedAt,
                           @JsonInclude(JsonInclude.Include.NON_NULL) ConfirmResponse resultSummary) {}

    record ConfirmResponse(String importId, String spaceId, String templateId, String userRoadmapId,
                           Status status, int stageCount, int moduleCount, int nodeCount,
                           int stage1ReadyNodeCount, int pendingNodeCount, int importedMaterialCount,
                           List<String> warnings) {}

    record AiPreviewRequest(String ownerId, String spaceId, String topic, String goal,
                            List<String> specifiedUrls, String scopeKeywords) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record AiPreviewResponse(List<Source> sources, CourseImportOutline outline, List<String> warnings) {}

    record AiContentRequest(String ownerId, String spaceId, String topic, String stageTitle, String nodeTitle,
                            List<String> objectives, List<String> searchKeywords, List<VideoResource> videoResources,
                            List<String> sourceSnippets) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record AiContentResponse(String lectureMarkdown, List<String> warnings) {}

    record StageGenerationResponse(String stageId, List<String> generatedNodeIds, List<String> failedNodeIds,
                                   int totalNodes) {}
}

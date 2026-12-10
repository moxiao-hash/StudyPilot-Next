package com.moxiao.studypilot.learningspace;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateLearningSpaceRequest(
        @NotBlank
        @Size(max = 120)
        String name,

        @NotBlank
        @Size(max = 120)
        String subject,

        @Size(max = 1000)
        String description,

        @Size(max = 1000)
        String scopeKeywords,

        Boolean activate
) {
}

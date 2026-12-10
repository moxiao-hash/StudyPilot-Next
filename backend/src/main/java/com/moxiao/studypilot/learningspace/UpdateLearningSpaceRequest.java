package com.moxiao.studypilot.learningspace;

import jakarta.validation.constraints.Size;

public record UpdateLearningSpaceRequest(
        @Size(max = 120)
        String name,

        @Size(max = 120)
        String subject,

        @Size(max = 1000)
        String description,

        @Size(max = 1000)
        String scopeKeywords
) {
}

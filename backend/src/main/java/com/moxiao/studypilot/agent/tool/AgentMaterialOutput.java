package com.moxiao.studypilot.agent.tool;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.moxiao.studypilot.material.api.MaterialResponse;
import tools.jackson.databind.ObjectMapper;

final class AgentMaterialOutput {
    private AgentMaterialOutput() {
    }

    static ObjectMapper withoutSpaceId(ObjectMapper mapper) {
        return mapper.rebuild().addMixIn(MaterialResponse.class, MaterialToolFields.class).build();
    }

    @JsonIgnoreProperties("spaceId")
    private interface MaterialToolFields {
    }
}

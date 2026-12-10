package com.moxiao.studypilot.learningspace;

import com.moxiao.studypilot.auth.security.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/learning-spaces")
public class LearningSpaceController {

    private final LearningSpaceService learningSpaceService;

    public LearningSpaceController(LearningSpaceService learningSpaceService) {
        this.learningSpaceService = learningSpaceService;
    }

    @GetMapping
    public List<LearningSpaceResponse> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return learningSpaceService.list(user.id());
    }

    @GetMapping("/current")
    public LearningSpaceResponse current(@AuthenticationPrincipal AuthenticatedUser user) {
        return learningSpaceService.current(user.id());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public LearningSpaceResponse create(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreateLearningSpaceRequest request
    ) {
        return learningSpaceService.create(user.id(), request);
    }

    @PostMapping("/{spaceId}/activate")
    public LearningSpaceResponse activate(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String spaceId
    ) {
        return learningSpaceService.activate(user.id(), spaceId);
    }

    @PatchMapping("/{spaceId}")
    public LearningSpaceResponse update(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String spaceId,
            @Valid @RequestBody UpdateLearningSpaceRequest request
    ) {
        return learningSpaceService.update(user.id(), spaceId, request);
    }

    @DeleteMapping("/{spaceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archive(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String spaceId
    ) {
        learningSpaceService.archive(user.id(), spaceId);
    }
}

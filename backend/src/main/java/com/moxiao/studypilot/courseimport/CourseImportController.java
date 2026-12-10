package com.moxiao.studypilot.courseimport;

import com.moxiao.studypilot.auth.security.AuthenticatedUser;
import com.moxiao.studypilot.courseimport.CourseImportDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/course-imports")
class CourseImportController {
    private final CourseImportService service;

    CourseImportController(CourseImportService service) {
        this.service = service;
    }

    @PostMapping("/preview")
    @ResponseStatus(HttpStatus.CREATED)
    PreviewResponse preview(@AuthenticationPrincipal AuthenticatedUser user, @Valid @RequestBody PreviewRequest request) {
        return service.preview(user.id(), request);
    }

    @GetMapping("/{importId}")
    PreviewResponse get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String importId) {
        return service.get(user.id(), importId);
    }

    @GetMapping
    List<PreviewResponse> list(@AuthenticationPrincipal AuthenticatedUser user,
                               @RequestParam(required = false) String spaceId) {
        return service.list(user.id(), spaceId);
    }

    @PostMapping("/{importId}/confirm")
    ConfirmResponse confirm(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String importId,
                            @Valid @RequestBody(required = false) ConfirmRequest request) {
        return service.confirm(user.id(), importId, request == null ? new ConfirmRequest(null, null, null) : request);
    }
}

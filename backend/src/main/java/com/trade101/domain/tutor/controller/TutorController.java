package com.trade101.domain.tutor.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.tutor.dto.CheckpointResponse;
import com.trade101.domain.tutor.dto.CompletionResponse;
import com.trade101.domain.tutor.dto.StepPortfolioRequest;
import com.trade101.domain.tutor.dto.StepPortfolioResponse;
import com.trade101.domain.tutor.dto.TutorActionRequest;
import com.trade101.domain.tutor.dto.TutorActionsRequest;
import com.trade101.domain.tutor.dto.TutorialDetailResponse;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import com.trade101.domain.tutor.service.TutorialProgressService;
import com.trade101.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me/tutor/tutorials")
public class TutorController implements TutorApi {
    private final TutorialProgressService tutorialProgressService;

    public TutorController(TutorialProgressService tutorialProgressService) {
        this.tutorialProgressService = tutorialProgressService;
    }

    @Override
    @GetMapping("/{tutorialId}")
    public ApiResponse<TutorialDetailResponse> getTutorial(@AuthenticationPrincipal Identity identity,
            @PathVariable String tutorialId) {
        return ApiResponse.ok(tutorialProgressService.getTutorial(tutorialId));
    }

    @Override
    @PostMapping("/{tutorialId}/checkpoints")
    public ApiResponse<CheckpointResponse> check(@AuthenticationPrincipal Identity identity,
            @PathVariable String tutorialId, @Valid @RequestBody TutorActionsRequest body) {
        return ApiResponse.ok(tutorialProgressService.check(tutorialId, toSandboxActions(body.actions())));
    }

    @Override
    @PostMapping("/{tutorialId}/portfolio")
    public ApiResponse<StepPortfolioResponse> getStepPortfolio(@AuthenticationPrincipal Identity identity,
            @PathVariable String tutorialId, @Valid @RequestBody StepPortfolioRequest body) {
        return ApiResponse.ok(tutorialProgressService.getStepPortfolio(tutorialId, body.stepId(), toSandboxActions(body.actions())));
    }

    @Override
    @PostMapping("/{tutorialId}/completions")
    public ApiResponse<CompletionResponse> complete(@AuthenticationPrincipal Identity identity,
            @PathVariable String tutorialId, @Valid @RequestBody TutorActionsRequest body) {
        return ApiResponse.ok(tutorialProgressService.complete(identity.memberId(), tutorialId, toSandboxActions(body.actions())));
    }

    @ModelAttribute
    private void disableCaching(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    private List<SandboxAction> toSandboxActions(List<TutorActionRequest> actions) {
        return actions.stream().map(action -> action == null ? null : action.toSandboxAction()).toList();
    }
}

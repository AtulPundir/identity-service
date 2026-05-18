package com.myapp.identityservice.controller;

import com.myapp.identityservice.dto.request.BatchResolveRequest;
import com.myapp.identityservice.dto.request.ResolveOrCreateUserRequest;
import com.myapp.identityservice.dto.response.ApiResponse;
import com.myapp.identityservice.dto.response.BatchResolveResponse;
import com.myapp.identityservice.dto.response.ResolveOrCreateUserResponse;
import com.myapp.identityservice.security.SecurityUtils;
import com.myapp.identityservice.service.BatchResolveService;
import com.myapp.identityservice.service.PlaceholderUserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users")
@Tag(name = "Placeholder Users", description = "Resolve or create placeholder users for unregistered contacts")
public class PlaceholderUserController {

    private static final Logger logger = LoggerFactory.getLogger(PlaceholderUserController.class);

    private final PlaceholderUserService placeholderUserService;
    private final BatchResolveService batchResolveService;
    private final SecurityUtils securityUtils;
    private final ObjectMapper objectMapper;

    public PlaceholderUserController(PlaceholderUserService placeholderUserService,
                                      BatchResolveService batchResolveService,
                                      SecurityUtils securityUtils,
                                      ObjectMapper objectMapper) {
        this.placeholderUserService = placeholderUserService;
        this.batchResolveService = batchResolveService;
        this.securityUtils = securityUtils;
        this.objectMapper = objectMapper;
    }

    @PostMapping("/resolve-or-create")
    @Operation(summary = "Resolve existing user or create a placeholder for a phone/email")
    public ResponseEntity<ApiResponse<ResolveOrCreateUserResponse>> resolveOrCreate(
            @Valid @RequestBody ResolveOrCreateUserRequest request) {
        String currentUserId = securityUtils.getCurrentUserId();

        try {
            logger.info("[resolveOrCreate] userId={}, request={}", currentUserId, objectMapper.writeValueAsString(request));
        } catch (Exception e) {
            logger.info("[resolveOrCreate] userId={}, request=(serialization failed)", currentUserId);
        }

        ResolveOrCreateUserResponse response = placeholderUserService.resolveOrCreate(request, currentUserId);

        try {
            logger.info("[resolveOrCreate] userId={}, response={}", currentUserId, objectMapper.writeValueAsString(response));
        } catch (Exception e) {
            logger.info("[resolveOrCreate] userId={}, response=(serialization failed)", currentUserId);
        }

        return ResponseEntity.ok(ApiResponse.success(response));
    }

    @PostMapping("/batch-resolve")
    @Operation(summary = "Batch resolve user display information with viewer-specific aliases")
    public ResponseEntity<ApiResponse<BatchResolveResponse>> batchResolve(
            @Valid @RequestBody BatchResolveRequest request) {
        String viewerUserId = securityUtils.getCurrentUserId();

        try {
            logger.info("[batchResolve] userId={}, request={}", viewerUserId, objectMapper.writeValueAsString(request));
        } catch (Exception e) {
            logger.info("[batchResolve] userId={}, request=(serialization failed)", viewerUserId);
        }

        BatchResolveResponse response = batchResolveService.batchResolve(request.getUserIds(), viewerUserId);

        try {
            logger.info("[batchResolve] userId={}, response={}", viewerUserId, objectMapper.writeValueAsString(response));
        } catch (Exception e) {
            logger.info("[batchResolve] userId={}, response=(serialization failed)", viewerUserId);
        }

        return ResponseEntity.ok(ApiResponse.success(response));
    }
}

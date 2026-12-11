package com.growdigitalbridge.asset.api;

import com.growdigitalbridge.asset.api.dto.AssetRequestDtos;
import com.growdigitalbridge.asset.domain.AssetRequestStatus;
import com.growdigitalbridge.asset.security.CurrentActor;
import com.growdigitalbridge.asset.service.AssetRequestService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/asset-requests")
class AssetRequestController {

    private final AssetRequestService service;

    AssetRequestController(AssetRequestService service) {
        this.service = service;
    }

    @PostMapping
    ResponseEntity<AssetRequestDtos.Response> create(@Valid @RequestBody AssetRequestDtos.CreateRequest request,
                                                       Authentication authentication) {
        AssetRequestDtos.Response created = service.create(request, authentication, CurrentActor.resolve());
        return ResponseEntity.created(URI.create("/api/v1/asset-requests/" + created.id())).body(created);
    }

    @GetMapping
    List<AssetRequestDtos.Response> pending() {
        return service.listPending();
    }

    @GetMapping("/me")
    List<AssetRequestDtos.Response> own(Authentication authentication) {
        return service.listOwn(authentication);
    }

    @PostMapping("/{id}/approve")
    AssetRequestDtos.Response approve(@PathVariable UUID id, Authentication authentication) {
        return service.decide(id, AssetRequestStatus.APPROVED, authentication, CurrentActor.resolve());
    }

    @PostMapping("/{id}/reject")
    AssetRequestDtos.Response reject(@PathVariable UUID id, Authentication authentication) {
        return service.decide(id, AssetRequestStatus.REJECTED, authentication, CurrentActor.resolve());
    }
}

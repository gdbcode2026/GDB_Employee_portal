package com.growdigitalbridge.asset.repository;

import com.growdigitalbridge.asset.domain.AssetRequest;
import com.growdigitalbridge.asset.domain.AssetRequestStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AssetRequestRepository extends JpaRepository<AssetRequest, UUID> {

    List<AssetRequest> findByStatusOrderByCreatedAtAsc(AssetRequestStatus status);

    List<AssetRequest> findByEmployeeRefOrderByCreatedAtDesc(UUID employeeRef);
}

package com.growdigitalbridge.payroll.repository;

import com.growdigitalbridge.payroll.domain.PayrollCorrectionRunFlag;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PayrollCorrectionRunFlagRepository extends JpaRepository<PayrollCorrectionRunFlag, UUID> {

    List<PayrollCorrectionRunFlag> findByCorrectionIdIn(Collection<UUID> correctionIds);
}

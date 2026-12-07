package com.growdigitalbridge.payroll.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The company identity printed on payslips. Presentation only - nothing here takes part in any
 * calculation. Values live in application.yml; a missing value stops the service at start-up
 * rather than producing a payslip with a blank or invented company detail.
 */
@ConfigurationProperties(prefix = "gdb.payslip.company")
public record PayslipBrandingProperties(String name, List<String> addressLines, String gstin, String footerDeclaration) {

    public PayslipBrandingProperties {
        require(name, "name");
        require(gstin, "gstin");
        require(footerDeclaration, "footer-declaration");
        if (addressLines == null || addressLines.isEmpty()) {
            throw new IllegalArgumentException("gdb.payslip.company.address-lines must be configured.");
        }
        addressLines = List.copyOf(addressLines);
    }

    private static void require(String value, String property) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("gdb.payslip.company." + property + " must be configured.");
        }
    }
}

package com.growdigitalbridge.payroll.payslip;

import com.growdigitalbridge.payroll.api.dto.PayslipDtos;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Presentation-only text rules shared by the payslip layout: Indian Rupee grouping, readable
 * component labels and a conventional row order. Amounts are never derived or altered here.
 * The employee portal mirrors these rules in lib/payslip.ts - keep the two in step.
 */
final class PayslipText {

    enum Section { EARNING, DEDUCTION }

    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("BASIC", "Basic Salary"), Map.entry("BASIC_SALARY", "Basic Salary"),
            Map.entry("HRA", "House Rent Allowance"), Map.entry("HOUSE_RENT_ALLOWANCE", "House Rent Allowance"),
            Map.entry("DA", "Dearness Allowance"), Map.entry("DEARNESS_ALLOWANCE", "Dearness Allowance"),
            Map.entry("SPECIAL_ALLOWANCE", "Special Allowance"),
            Map.entry("PT", "Professional Tax"), Map.entry("PROFESSIONAL_TAX", "Professional Tax"),
            Map.entry("TDS", "TDS / Income Tax"), Map.entry("INCOME_TAX", "TDS / Income Tax"),
            Map.entry("PF", "Employee PF"), Map.entry("EMPLOYEE_PF", "Employee PF"),
            Map.entry("ESI", "Employee ESI"), Map.entry("EMPLOYEE_ESI", "Employee ESI"));

    private static final Set<String> ACRONYMS = Set.of("PF", "ESI", "EPF", "EPS", "EDLI", "LTA", "NPS", "TDS", "DA", "HRA", "LOP", "CTC");

    /** Conventional order for the familiar components; anything else follows in the order payroll recorded it. */
    private static final List<String> EARNING_ORDER = List.of("Basic Salary", "House Rent Allowance", "Dearness Allowance", "Special Allowance");
    private static final List<String> DEDUCTION_ORDER = List.of("Professional Tax", "TDS / Income Tax", "Employee PF", "Employee ESI");

    private PayslipText() { }

    static String label(String code) {
        if (code == null || code.isBlank()) {
            return "Other";
        }
        String key = code.trim().toUpperCase(Locale.ROOT);
        String known = LABELS.get(key);
        if (known != null) {
            return known;
        }
        return Arrays.stream(key.split("[_\\s]+"))
                .filter(word -> !word.isEmpty())
                .map(word -> ACRONYMS.contains(word) ? word : word.charAt(0) + word.substring(1).toLowerCase(Locale.ROOT))
                .collect(Collectors.joining(" "));
    }

    static List<PayslipDtos.ComponentLine> ordered(List<PayslipDtos.ComponentLine> lines, Section section) {
        List<String> order = section == Section.EARNING ? EARNING_ORDER : DEDUCTION_ORDER;
        return lines.stream()
                .sorted(Comparator.comparingInt((PayslipDtos.ComponentLine line) -> {
                    int index = order.indexOf(label(line.code()));
                    return index < 0 ? order.size() : index;
                }))
                .toList();
    }

    /** Indian grouping with two decimals, e.g. {@code ₹1,00,000.00}. */
    static String rupees(BigDecimal amount) {
        if (amount == null) {
            return "-";
        }
        BigDecimal value = amount.setScale(2, RoundingMode.HALF_UP);
        String plain = value.abs().toPlainString();
        int point = plain.indexOf('.');
        String whole = plain.substring(0, point);
        if (whole.length() > 3) {
            String leading = whole.substring(0, whole.length() - 3).replaceAll("\\B(?=(\\d{2})+(?!\\d))", ",");
            whole = leading + "," + whole.substring(whole.length() - 3);
        }
        return (value.signum() < 0 ? "-" : "") + "₹" + whole + plain.substring(point);
    }
}

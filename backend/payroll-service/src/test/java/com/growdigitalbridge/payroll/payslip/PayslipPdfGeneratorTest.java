package com.growdigitalbridge.payroll.payslip;

import com.growdigitalbridge.payroll.api.dto.PayslipDtos;
import com.growdigitalbridge.payroll.config.PayslipBrandingProperties;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PayslipPdfGeneratorTest {

    private final PayslipPdfGenerator generator = new PayslipPdfGenerator(configuredBranding());

    /** The values the service really starts with, read from application.yml. */
    private static PayslipBrandingProperties configuredBranding() {
        try {
            var sources = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"));
            return new Binder(ConfigurationPropertySources.from(sources))
                    .bind("gdb.payslip.company", PayslipBrandingProperties.class).get();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static PayslipDtos.ComponentLine line(String code, String amount) {
        return new PayslipDtos.ComponentLine(code, new BigDecimal(amount));
    }

    private static PayslipDtos.Detail detail(String name, String designation, List<PayslipDtos.ComponentLine> earnings,
                                              List<PayslipDtos.ComponentLine> deductions, String gross, String total, String net,
                                              String words) {
        return new PayslipDtos.Detail(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                2026, 3, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), LocalDate.of(2026, 4, 1),
                "EMP-0042", name, designation, null, LocalDate.of(2022, 6, 1),
                earnings, deductions, List.of(),
                new BigDecimal(gross), new BigDecimal(total), new BigDecimal(net), words,
                new PayslipDtos.YtdInfo(false, null, null), new PayslipDtos.TaxInfo(false, null, null),
                Instant.parse("2026-04-02T10:15:30Z"));
    }

    private PayslipDtos.Detail sample() {
        return new PayslipDtos.Detail(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                2026, 3, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), LocalDate.of(2026, 4, 1),
                "EMP-0042", "Asha Rao", "Software Engineer", null, LocalDate.of(2022, 6, 1),
                List.of(line("BASIC_SALARY", "50000.00"), line("HRA", "20000.00")),
                List.of(line("PF", "6000.00")),
                List.of(line("EMPLOYER_PF", "6000.00")),
                new BigDecimal("70000.00"), new BigDecimal("6000.00"), new BigDecimal("64000.00"),
                "Sixty Four Thousand Rupees Only",
                new PayslipDtos.YtdInfo(true, new BigDecimal("140000.00"), new BigDecimal("12000.00")),
                new PayslipDtos.TaxInfo(false, null, null),
                Instant.parse("2026-04-02T10:15:30Z"));
    }

    private static String textOf(PDDocument document) throws IOException {
        return new PDFTextStripper().getText(document).replaceAll("\\s+", " ");
    }

    private static String textOfPage(PDDocument document, int page) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        return stripper.getText(document).replaceAll("\\s+", " ");
    }

    private static List<TextPosition> glyphs(PDDocument document) throws IOException {
        List<TextPosition> positions = new ArrayList<>();
        new PDFTextStripper() {
            @Override
            protected void writeString(String text, List<TextPosition> textPositions) throws IOException {
                positions.addAll(textPositions);
                super.writeString(text, textPositions);
            }
        }.getText(document);
        return positions;
    }

    private static int occurrences(String text, String part) {
        int count = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) {
            count++;
        }
        return count;
    }

    @Test
    void rendersASinglePageA4PdfContainingEveryDocumentedSection() throws Exception {
        byte[] pdf = generator.render(sample());
        assertThat(pdf).isNotEmpty();

        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(document.getNumberOfPages()).isEqualTo(1);
            assertThat(document.getPage(0).getMediaBox().getWidth()).isEqualTo(PDRectangle.A4.getWidth());
            assertThat(document.getPage(0).getMediaBox().getHeight()).isEqualTo(PDRectangle.A4.getHeight());
            String text = textOf(document);

            assertThat(text).contains("Grow Digital Bridge");
            assertThat(text).contains("EMPLOYEE SUMMARY");
            assertThat(text).contains("Asha Rao");
            assertThat(text).contains("EMP-0042");
            assertThat(text).contains("Software Engineer");
            assertThat(text).contains("EARNINGS").contains("DEDUCTIONS");
            assertThat(text).contains("Basic Salary ₹50,000.00");
            assertThat(text).contains("House Rent Allowance ₹20,000.00");
            assertThat(text).contains("Employee PF ₹6,000.00");
            assertThat(text).contains("Gross Earnings ₹70,000.00");
            assertThat(text).contains("Total Deductions ₹6,000.00");
            assertThat(text).contains("TOTAL NET PAYABLE").contains("Employee Net Pay").contains("₹64,000.00");
            assertThat(text).contains("Sixty Four Thousand Rupees Only");
            // The sample holds employer contributions and year-to-date figures; neither is printed.
            assertThat(text).doesNotContain("Employer Contributions").doesNotContain("Employer PF");
            assertThat(text).doesNotContain("Year-to-Date").doesNotContain("YTD").doesNotContain("₹1,40,000.00");
            assertThat(text).doesNotContain("Tax Information");
            assertThat(text).contains("Page 1 of 1");
            // Readable labels replace internal component codes, and amounts use the Rupee sign with Indian grouping.
            assertThat(text).doesNotContain("BASIC_SALARY").doesNotContain("EMPLOYER_PF").doesNotContain("Rs.");
            assertThat(text).contains("March 2026").contains("01/04/2026").contains("01/06/2022");
        }
    }

    @Test
    void printsTheOfficialCompanyDetailsAndDeclaration() throws Exception {
        try (PDDocument document = Loader.loadPDF(generator.render(sample()))) {
            String text = textOf(document);

            assertThat(text).contains("Grow Digital Bridge Solutions (OPC) Pvt Ltd");
            assertThat(text).contains("43/B, 1st Floor, New Raja Colony, Aanaikatimaithanam, Bheemanagar,");
            assertThat(text).contains("Tiruchirappalli, Tamil Nadu – 620001");
            assertThat(text).contains("GSTIN: 33AANCG3917G1ZM");
            assertThat(text).contains("This document has been automatically generated by GDB Payroll; therefore, a signature is not required.");
            assertThat(text).doesNotContain("Grow Digital Bridge Solution (");
            assertThat(text).doesNotContain("AI-Powered");
        }
    }

    @Test
    void neitherPaidDaysNorLopDaysNorAPlaceholderForThemAppears() throws Exception {
        try (PDDocument document = Loader.loadPDF(generator.render(sample()))) {
            String text = textOf(document);

            assertThat(text).doesNotContainIgnoringCase("Paid Days");
            assertThat(text).doesNotContainIgnoringCase("LOP");
            // Every field of this sample has a value, so no placeholder of any kind is expected.
            assertThat(text).doesNotContainIgnoringCase("Not available");
            assertThat(text).contains("Employee Net Pay").contains("₹64,000.00");
        }
    }

    @Test
    void embedsOnlyNotoSansRegularMediumAndBoldAndTheLogoOnce() throws Exception {
        try (PDDocument document = Loader.loadPDF(generator.render(sample()))) {
            PDPage page = document.getPage(0);
            Set<String> fonts = new LinkedHashSet<>();
            for (COSName name : page.getResources().getFontNames()) {
                PDFont font = page.getResources().getFont(name);
                assertThat(font.isEmbedded()).isTrue();
                fonts.add(font.getName().replaceFirst("^[A-Z]{6}\\+", ""));
            }
            assertThat(fonts).containsExactlyInAnyOrder("NotoSans-Regular", "NotoSans-Medium", "NotoSans-Bold");

            List<PDImageXObject> images = new ArrayList<>();
            for (COSName name : page.getResources().getXObjectNames()) {
                if (page.getResources().getXObject(name) instanceof PDImageXObject image) {
                    images.add(image);
                }
            }
            assertThat(images).hasSize(1);
        }
    }

    @Test
    void unavailableEmployeeFieldsAreRenderedSafelyRatherThanFabricated() throws Exception {
        PayslipDtos.Detail withoutProfile = new PayslipDtos.Detail(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), 2026, 1, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), null,
                null, null, null, null, null,
                List.of(line("BASIC_SALARY", "30000.00")),
                List.of(), List.of(),
                new BigDecimal("30000.00"), BigDecimal.ZERO, new BigDecimal("30000.00"),
                "Thirty Thousand Rupees Only",
                new PayslipDtos.YtdInfo(false, null, null),
                new PayslipDtos.TaxInfo(false, null, null),
                Instant.parse("2026-02-01T00:00:00Z"));

        byte[] pdf = generator.render(withoutProfile);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            String text = textOf(document);
            assertThat(text).containsPattern("Employee Name ?: ?Not available");
            assertThat(text).containsPattern("Designation ?: ?Not available");
            assertThat(text).containsPattern("Employee ID ?: ?Not available");
            assertThat(text).containsPattern("Date of Joining ?: ?Not available");
            assertThat(text).containsPattern("Pay Date ?: ?Not available");
            assertThat(text).doesNotContain("Department");
            assertThat(text).doesNotContainIgnoringCase("Paid Days").doesNotContainIgnoringCase("LOP");
            assertThat(text).doesNotContain("Employer Contributions").doesNotContain("Year-to-Date").doesNotContain("Tax Information");
            // Only components that exist get a row - no artificial zero rows.
            assertThat(text).doesNotContain("House Rent Allowance").doesNotContain("Dearness Allowance")
                    .doesNotContain("Special Allowance").doesNotContain("Professional Tax");
        }
    }

    @Test
    void printsDepartmentAndTheTaxRowButNoSeparateTaxSection() throws Exception {
        PayslipDtos.Detail base = sample();
        PayslipDtos.Detail withTax = new PayslipDtos.Detail(base.id(), base.employeeRef(), base.runId(), base.periodId(),
                base.documentRef(), base.periodYear(), base.periodMonth(), base.periodStart(), base.periodEnd(), base.paymentDate(),
                base.employeeNumber(), base.employeeName(), base.designation(), "Engineering", base.joiningDate(),
                base.earnings(), List.of(line("TDS", "3500.00")), List.of(),
                base.grossPay(), new BigDecimal("3500.00"), new BigDecimal("66500.00"), "Sixty Six Thousand Five Hundred Rupees Only",
                base.ytd(), new PayslipDtos.TaxInfo(true, new BigDecimal("3500.00"), new BigDecimal("7000.00")), base.generatedAt());

        try (PDDocument document = Loader.loadPDF(generator.render(withTax))) {
            String text = textOf(document);
            assertThat(text).containsPattern("Department ?: ?Engineering");
            assertThat(text).contains("TDS / Income Tax ₹3,500.00");
            assertThat(text).doesNotContain("Tax Information").doesNotContain("Tax Deducted").doesNotContain("₹7,000.00");
        }
    }

    @Test
    void longNamesAndDesignationsWrapInsideTheirColumn() throws Exception {
        String name = "Venkata Subramanya Raghavendra Narasimhan Balasubramaniam Krishnamoorthy Iyengar";
        String designation = "Senior Principal Software Architect and Engineering Manager, Platform Reliability and Developer Experience";
        String unbroken = "Extraordinarily".repeat(5);
        PayslipDtos.Detail slip = detail(name, designation + " " + unbroken, List.of(line("BASIC_SALARY", "123456789.50")),
                List.of(), "123456789.50", "0.00", "123456789.50",
                "Twelve Crore Thirty Four Lakh Fifty Six Thousand Seven Hundred Eighty Nine Rupees and Fifty Paise Only");

        try (PDDocument document = Loader.loadPDF(generator.render(slip))) {
            String text = textOf(document);
            for (String word : (name + " " + designation).split(" ")) {
                assertThat(text).contains(word);
            }
            assertThat(text.replace(" ", "")).contains(unbroken);
            assertThat(text).contains("₹12,34,56,789.50");
            assertThat(text).contains("Twelve Crore").contains("Fifty Paise Only");
            // Nothing leaves the page margins.
            assertThat(glyphs(document)).allSatisfy(glyph -> {
                assertThat(glyph.getXDirAdj()).isGreaterThanOrEqualTo(35.5f);
                assertThat(glyph.getXDirAdj() + glyph.getWidthDirAdj()).isLessThanOrEqualTo(PDRectangle.A4.getWidth() - 35f);
            });
        }
    }

    @Test
    void manyComponentsFlowOntoFurtherPagesWithoutSplittingRowsOrSeparatingTheTotals() throws Exception {
        List<PayslipDtos.ComponentLine> earnings = new ArrayList<>();
        List<PayslipDtos.ComponentLine> deductions = new ArrayList<>();
        for (int i = 10; i < 70; i++) {
            earnings.add(line("ALLOWANCE_" + i, (1000 + i) + ".00"));
        }
        for (int i = 10; i < 50; i++) {
            deductions.add(line("RECOVERY_" + i, (100 + i) + ".00"));
        }
        PayslipDtos.Detail slip = detail("Asha Rao", "Software Engineer", earnings, deductions,
                "62370.00", "5180.00", "57190.00", "Fifty Seven Thousand One Hundred Ninety Rupees Only");

        try (PDDocument document = Loader.loadPDF(generator.render(slip))) {
            int pages = document.getNumberOfPages();
            assertThat(pages).isGreaterThan(1);
            String text = textOf(document);
            assertThat(text).contains("Page 1 of " + pages).contains("Page " + pages + " of " + pages);
            assertThat(textOfPage(document, 2)).contains("EARNINGS (CONTINUED)").contains("Grow Digital Bridge Solutions")
                    .contains("March 2026").contains("Asha Rao");

            for (int i = 10; i < 70; i++) {
                String row = "Allowance " + i + " ₹1,0" + i + ".00";
                assertThat(occurrences(text, "Allowance " + i + " ")).isEqualTo(1);
                // Label and amount of a row are on the same page.
                int page = 1;
                while (!textOfPage(document, page).contains("Allowance " + i + " ")) {
                    page++;
                }
                assertThat(textOfPage(document, page)).contains(row);
            }
            assertThat(occurrences(text, "Recovery 49 ")).isEqualTo(1);
            assertThat(occurrences(text, "TOTAL NET PAYABLE")).isEqualTo(1);

            int totalsPage = 1;
            while (!textOfPage(document, totalsPage).contains("TOTAL NET PAYABLE")) {
                totalsPage++;
            }
            assertThat(textOfPage(document, totalsPage))
                    .contains("Gross Earnings ₹62,370.00").contains("Total Deductions ₹5,180.00")
                    .contains("₹57,190.00").contains("Amount In Words");
            // Body text stays above the page-footer band.
            assertThat(glyphs(document)).allSatisfy(glyph -> assertThat(glyph.getYDirAdj())
                    .satisfiesAnyOf(
                            y -> assertThat(y).isLessThanOrEqualTo(PDRectangle.A4.getHeight() - 52f),
                            y -> assertThat(y).isBetween(PDRectangle.A4.getHeight() - 25f, PDRectangle.A4.getHeight() - 23f)));
        }
    }

    @Test
    void controlCharactersAreHarmlessButAnUnsupportedScriptFailsInsteadOfPrintingAWrongName() throws Exception {
        PayslipDtos.Detail withBreaks = detail("Asha\n\tRao", "Software Engineer", List.of(line("BASIC_SALARY", "1.00")),
                List.of(), "1.00", "0.00", "1.00", "One Rupees Only");
        try (PDDocument document = Loader.loadPDF(generator.render(withBreaks))) {
            assertThat(textOf(document)).contains("Asha Rao");
        }

        PayslipDtos.Detail tamil = detail("பாலாஜி", "Software Engineer", List.of(line("BASIC_SALARY", "1.00")),
                List.of(), "1.00", "0.00", "1.00", "One Rupees Only");
        assertThatThrownBy(() -> generator.render(tamil)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void rupeeAmountsUseIndianGrouping() {
        assertThat(PayslipText.rupees(BigDecimal.ZERO)).isEqualTo("₹0.00");
        assertThat(PayslipText.rupees(new BigDecimal("999"))).isEqualTo("₹999.00");
        assertThat(PayslipText.rupees(new BigDecimal("1000"))).isEqualTo("₹1,000.00");
        assertThat(PayslipText.rupees(new BigDecimal("100000"))).isEqualTo("₹1,00,000.00");
        assertThat(PayslipText.rupees(new BigDecimal("12345678.905"))).isEqualTo("₹1,23,45,678.91");
        assertThat(PayslipText.rupees(new BigDecimal("-1500.5"))).isEqualTo("-₹1,500.50");
    }

    @Test
    void componentCodesBecomeReadableLabelsInAConventionalOrder() {
        assertThat(PayslipText.label("OTHER_ALLOWANCE")).isEqualTo("Other Allowance");
        assertThat(PayslipText.label("LTA")).isEqualTo("LTA");
        assertThat(PayslipText.label("PF")).isEqualTo("Employee PF");
        assertThat(PayslipText.ordered(List.of(line("OTHER_ALLOWANCE", "1"), line("HRA", "2"), line("BONUS", "3"), line("BASIC_SALARY", "4")),
                PayslipText.Section.EARNING))
                .extracting(PayslipDtos.ComponentLine::code)
                .containsExactly("BASIC_SALARY", "HRA", "OTHER_ALLOWANCE", "BONUS");
    }
}

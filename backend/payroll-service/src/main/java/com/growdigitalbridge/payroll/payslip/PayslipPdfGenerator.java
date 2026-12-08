package com.growdigitalbridge.payroll.payslip;

import com.growdigitalbridge.payroll.api.dto.PayslipDtos;
import com.growdigitalbridge.payroll.config.PayslipBrandingProperties;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.stereotype.Component;

/**
 * Renders {@link PayslipDtos.Detail} as a print-friendly A4 payslip: company header, employee
 * summary with a net-pay card, a two-column earnings/deductions table, net payable and amount in
 * words. Long values wrap and long component lists flow onto further pages. By the company’s
 * decision the payslip does not print employer contributions, year-to-date totals, a separate tax
 * section, paid days or loss-of-pay days; the payslip API still returns what payroll holds.
 *
 * <p>Presentation only: every figure is printed exactly as supplied. Type is Noto Sans (Regular,
 * Medium, Bold), embedded as a subset, which carries the Rupee sign. Characters the font has no
 * glyph for (for example Tamil script) make rendering fail, so the failure is recorded rather than
 * a payslip being issued with a wrong name.
 */
@Component
public class PayslipPdfGenerator {

    private static final String NOT_AVAILABLE = "Not available";

    private static final float WIDTH = PDRectangle.A4.getWidth();
    private static final float HEIGHT = PDRectangle.A4.getHeight();
    private static final float LEFT = 36f;
    private static final float RIGHT = WIDTH - 36f;
    private static final float MIDDLE = WIDTH / 2f;
    private static final float BOTTOM_LIMIT = HEIGHT - 52f;

    private static final Color INK = new Color(0x14, 0x1B, 0x2B);
    private static final Color MUTED = new Color(0x67, 0x6F, 0x7E);
    private static final Color SILVER = new Color(0xCB, 0xD0, 0xD8);
    private static final Color FILL = new Color(0xF2, 0xF3, 0xF5);
    private static final Color CARD = new Color(0xF8, 0xF9, 0xFB);
    private static final Color BLUE = new Color(0x0A, 0x4F, 0xB4);
    private static final Color BLUE_TINT = new Color(0xEA, 0xF2, 0xFD);

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final PayslipBrandingProperties branding;
    private final byte[] regularFont = resource("/fonts/NotoSans-Regular.ttf");
    private final byte[] mediumFont = resource("/fonts/NotoSans-Medium.ttf");
    private final byte[] boldFont = resource("/fonts/NotoSans-Bold.ttf");
    private final byte[] logo = resource("/payslip/gdb-logo.png");

    public PayslipPdfGenerator(PayslipBrandingProperties branding) {
        this.branding = branding;
    }

    public byte[] render(PayslipDtos.Detail payslip) {
        try (PDDocument document = new PDDocument()) {
            Layout layout = new Layout(document, payslip);
            layout.draw();

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to render payslip PDF.", e);
        }
    }

    private static byte[] resource(String path) {
        try (InputStream in = PayslipPdfGenerator.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Payslip resource " + path + " is missing.");
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read payslip resource " + path + ".", e);
        }
    }

    /**
     * One rendering pass. Vertical positions are measured downwards from the top of the page
     * ({@code top}), which {@link #y(float)} converts to PDF coordinates.
     */
    private final class Layout {

        private final PDDocument document;
        private final PayslipDtos.Detail payslip;
        private final PDFont regular;
        private final PDFont medium;
        private final PDFont bold;
        private final PDImageXObject logoImage;
        private PDPageContentStream content;
        private float top;

        Layout(PDDocument document, PayslipDtos.Detail payslip) throws IOException {
            this.document = document;
            this.payslip = payslip;
            this.regular = PDType0Font.load(document, new java.io.ByteArrayInputStream(regularFont), true);
            this.medium = PDType0Font.load(document, new java.io.ByteArrayInputStream(mediumFont), true);
            this.bold = PDType0Font.load(document, new java.io.ByteArrayInputStream(boldFont), true);
            this.logoImage = PDImageXObject.createFromByteArray(document, logo, "gdb-logo");
        }

        void draw() throws IOException {
            try {
                openPage();
                companyHeader();
                employeeSummary();
                earningsAndDeductions();
                netPayable();
                amountInWords();
                declaration();
            } finally {
                if (content != null) {
                    content.close();
                }
            }
            pageFooters();
        }

        // ---- pages ----

        private void openPage() throws IOException {
            if (content != null) {
                content.close();
            }
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            content = new PDPageContentStream(document, page);
            top = 36f;
        }

        private void newPage() throws IOException {
            openPage();
            continuationHeader();
        }

        /** Starts a new page when a block of this height would run past the printable area. */
        private void ensureSpace(float height) throws IOException {
            if (top + height > BOTTOM_LIMIT) {
                newPage();
            }
        }

        // ---- header ----

        private void companyHeader() throws IOException {
            float logoWidth = 112f;
            float logoHeight = logoWidth * logoImage.getHeight() / logoImage.getWidth();
            content.drawImage(logoImage, LEFT, y(top + 4 + logoHeight), logoWidth, logoHeight);

            float x = LEFT + logoWidth + 14;
            float line = top + 14;
            for (String part : wrap(branding.name(), bold, 15, 280)) {
                text(bold, 15, INK, x, line, part);
                line += 19;
            }
            line -= 5;
            for (String address : branding.addressLines()) {
                for (String part : wrap(address, regular, 8, RIGHT - x)) {
                    text(regular, 8, MUTED, x, line, part);
                    line += 11.5f;
                }
            }
            text(regular, 8, MUTED, x, line + 1.5f, "GSTIN: " + branding.gstin());

            textRight(regular, 9, MUTED, RIGHT, top + 11, "Payslip For the Month");
            textRight(bold, 13, BLUE, RIGHT, top + 29, periodLabel());

            top = Math.max(line + 1.5f, top + 4 + logoHeight) + 14;
            rule(LEFT, RIGHT, top, BLUE, 1.2f);
        }

        private void continuationHeader() throws IOException {
            float logoWidth = 52f;
            float logoHeight = logoWidth * logoImage.getHeight() / logoImage.getWidth();
            content.drawImage(logoImage, LEFT, y(top + logoHeight), logoWidth, logoHeight);
            float x = LEFT + logoWidth + 10;
            text(bold, 10, INK, x, top + 13, branding.name());
            String who = orNotAvailable(payslip.employeeName()) + "  |  Employee ID: " + orNotAvailable(payslip.employeeNumber());
            float line = top + 27;
            for (String part : wrap(who, regular, 8, RIGHT - x)) {
                text(regular, 8, MUTED, x, line, part);
                line += 11;
            }
            textRight(bold, 10, BLUE, RIGHT, top + 13, periodLabel());
            top = Math.max(line - 4, top + logoHeight) + 8;
            rule(LEFT, RIGHT, top, BLUE, 1.2f);
            top += 16;
        }

        // ---- employee summary and net pay card ----

        private void employeeSummary() throws IOException {
            top += 22;
            text(bold, 8, INK, LEFT, top, "EMPLOYEE SUMMARY");
            float sectionTop = top;

            List<String[]> fields = new ArrayList<>();
            fields.add(new String[] {"Employee Name", orNotAvailable(payslip.employeeName())});
            fields.add(new String[] {"Designation", orNotAvailable(payslip.designation())});
            fields.add(new String[] {"Employee ID", orNotAvailable(payslip.employeeNumber())});
            if (payslip.department() != null && !payslip.department().isBlank()) {
                fields.add(new String[] {"Department", payslip.department()});
            }
            fields.add(new String[] {"Date of Joining", date(payslip.joiningDate())});
            fields.add(new String[] {"Pay Period", periodLabel()});
            fields.add(new String[] {"Pay Date", date(payslip.paymentDate())});

            float cardLeft = 340f;
            float line = sectionTop + 23;
            for (String[] field : fields) {
                text(regular, 9, MUTED, LEFT, line, field[0]);
                text(regular, 9, MUTED, 144, line, ":");
                for (String part : wrap(field[1], medium, 9, cardLeft - 14 - 155)) {
                    text(medium, 9, INK, 155, line, part);
                    line += 12;
                }
                line += 8;
            }
            float fieldsBottom = line - 12;

            float cardTop = sectionTop + 12;
            float cardHeight = 76f;
            box(cardLeft, cardTop, RIGHT - cardLeft, cardHeight, 5, CARD, SILVER);
            fill(cardLeft + 14, cardTop + 18, 3, 40, BLUE);
            String net = PayslipText.rupees(payslip.netPay());
            float netSize = fit(net, bold, 19, RIGHT - cardLeft - 36);
            text(bold, netSize, INK, cardLeft + 24, cardTop + 37, net);
            text(regular, 8, MUTED, cardLeft + 24, cardTop + 54, "Employee Net Pay");

            top = Math.max(fieldsBottom, cardTop + cardHeight) + 18;
        }

        // ---- earnings and deductions ----

        private void earningsAndDeductions() throws IOException {
            List<PayslipDtos.ComponentLine> earnings = PayslipText.ordered(payslip.earnings(), PayslipText.Section.EARNING);
            List<PayslipDtos.ComponentLine> deductions = PayslipText.ordered(payslip.deductions(), PayslipText.Section.DEDUCTION);
            int rows = Math.max(earnings.size(), deductions.size());
            float totalRow = 30f;
            // The totals, net payable and amount in words stay together with the final row.
            float tail = totalRow + 16 + 52 + 30;

            List<Cell[]> cells = new ArrayList<>();
            for (int i = 0; i < rows; i++) {
                cells.add(new Cell[] {
                        i < earnings.size() ? cell(earnings.get(i)) : null,
                        i < deductions.size() ? cell(deductions.get(i)) : null});
            }

            ensureSpace(30 + (rows == 0 ? tail : rowHeight(cells.get(0)) + (rows == 1 ? tail : 0)));
            float tableTop = top;
            columnHeader(false);

            for (int i = 0; i < rows; i++) {
                Cell[] row = cells.get(i);
                float height = rowHeight(row);
                // A row that is not the last also leaves room for the "continued" note below the table.
                if (top + height + (i == rows - 1 ? tail : 18) > BOTTOM_LIMIT) {
                    tableOutline(tableTop, top + 4);
                    textRight(regular, 7.5f, MUTED, RIGHT, top + 15, "Continued on next page");
                    newPage();
                    tableTop = top;
                    columnHeader(true);
                }
                drawCell(row[0], LEFT, MIDDLE, top);
                drawCell(row[1], MIDDLE, RIGHT, top);
                top += height;
            }

            if (top + tail > BOTTOM_LIMIT) {
                tableOutline(tableTop, top + 4);
                newPage();
                tableTop = top;
                columnHeader(true);
            }
            top += 4;
            fill(LEFT + 0.5f, top, RIGHT - LEFT - 1, totalRow, FILL);
            total(LEFT, MIDDLE, "Gross Earnings", payslip.grossPay());
            total(MIDDLE, RIGHT, "Total Deductions", payslip.totalDeductions());
            top += totalRow;
            tableOutline(tableTop, top);
        }

        private void columnHeader(boolean continued) throws IOException {
            String suffix = continued ? " (CONTINUED)" : "";
            text(bold, 8, INK, LEFT + 14, top + 18, "EARNINGS" + suffix);
            textRight(bold, 8, INK, MIDDLE - 14, top + 18, "AMOUNT");
            text(bold, 8, INK, MIDDLE + 14, top + 18, "DEDUCTIONS" + suffix);
            textRight(bold, 8, INK, RIGHT - 14, top + 18, "AMOUNT");
            dashed(LEFT + 14, MIDDLE - 14, top + 28);
            dashed(MIDDLE + 14, RIGHT - 14, top + 28);
            top += 32;
        }

        private void tableOutline(float from, float to) throws IOException {
            box(LEFT, from, RIGHT - LEFT, to - from, 5, null, SILVER);
            content.setStrokingColor(SILVER);
            content.setLineWidth(0.8f);
            content.moveTo(MIDDLE, y(from));
            content.lineTo(MIDDLE, y(to));
            content.stroke();
        }

        private Cell cell(PayslipDtos.ComponentLine line) throws IOException {
            String amount = PayslipText.rupees(line.amount());
            float labelWidth = (MIDDLE - LEFT) - 36 - width(amount, bold, 9);
            return new Cell(wrap(PayslipText.label(line.code()), regular, 9, labelWidth), amount);
        }

        private float rowHeight(Cell[] row) {
            int lines = 1;
            for (Cell cell : row) {
                if (cell != null) {
                    lines = Math.max(lines, cell.label().size());
                }
            }
            return 11.5f * lines + 11f;
        }

        private void drawCell(Cell cell, float from, float to, float rowTop) throws IOException {
            if (cell == null) {
                return;
            }
            float line = rowTop + 13;
            for (String part : cell.label()) {
                text(regular, 9, INK, from + 14, line, part);
                line += 11.5f;
            }
            textRight(bold, 9, INK, to - 14, rowTop + 13, cell.amount());
        }

        private void total(float from, float to, String label, BigDecimal amount) throws IOException {
            text(bold, 9, INK, from + 14, top + 19, label);
            textRight(bold, 9, INK, to - 14, top + 19, PayslipText.rupees(amount));
        }

        // ---- net payable and words ----

        private void netPayable() throws IOException {
            top += 16;
            ensureSpace(52 + 30);
            float height = 52f;
            float split = 408f;
            fill(split, top + 0.5f, RIGHT - split - 0.5f, height - 1, BLUE_TINT);
            box(LEFT, top, RIGHT - LEFT, height, 5, null, SILVER);
            text(bold, 9, INK, LEFT + 14, top + 23, "TOTAL NET PAYABLE");
            text(regular, 8, MUTED, LEFT + 14, top + 38, "Gross Earnings - Total Deductions");
            String net = PayslipText.rupees(payslip.netPay());
            textRight(bold, fit(net, bold, 13, RIGHT - split - 24), BLUE, RIGHT - 14, top + 31, net);
            top += height;
        }

        private void amountInWords() throws IOException {
            String label = "Amount In Words : ";
            String words = clean(payslip.amountInWords());
            float labelWidth = width(label, regular, 9);
            List<String> lines = wrap(words, medium, 9, RIGHT - LEFT - labelWidth);
            ensureSpace(18 + 12 * lines.size());
            top += 22;
            float x = lines.size() == 1 ? RIGHT - labelWidth - width(lines.get(0), medium, 9) : LEFT;
            text(regular, 9, MUTED, x, top, label);
            for (String part : lines) {
                text(medium, 9, INK, x + labelWidth, top, part);
                top += 12;
            }
            top -= 12;
        }

        // ---- footer ----

        private void declaration() throws IOException {
            List<String> lines = wrap(branding.footerDeclaration(), regular, 8, RIGHT - LEFT);
            ensureSpace(36 + 11 * lines.size());
            top += 22;
            rule(LEFT, RIGHT, top, SILVER, 0.8f);
            top += 18;
            for (String part : lines) {
                text(regular, 8, MUTED, (WIDTH - width(part, regular, 8)) / 2, top, part);
                top += 11;
            }
        }

        private void pageFooters() throws IOException {
            int pages = document.getNumberOfPages();
            String generated = "Private and Confidential  |  Generated: "
                    + DATE.format(payslip.generatedAt().atZone(INDIA));
            for (int i = 0; i < pages; i++) {
                try (PDPageContentStream footer = new PDPageContentStream(document, document.getPage(i),
                        PDPageContentStream.AppendMode.APPEND, true, true)) {
                    content = footer;
                    text(regular, 7, MUTED, LEFT, HEIGHT - 24, generated);
                    textRight(regular, 7, MUTED, RIGHT, HEIGHT - 24, "Page " + (i + 1) + " of " + pages);
                }
            }
            content = null;
        }

        // ---- drawing primitives ----

        private float y(float fromTop) {
            return HEIGHT - fromTop;
        }

        private void text(PDFont font, float size, Color color, float x, float baseline, String value) throws IOException {
            content.beginText();
            content.setFont(font, size);
            content.setNonStrokingColor(color);
            content.newLineAtOffset(x, y(baseline));
            content.showText(clean(value));
            content.endText();
        }

        private void textRight(PDFont font, float size, Color color, float rightX, float baseline, String value) throws IOException {
            text(font, size, color, rightX - width(value, font, size), baseline, value);
        }

        private float width(String value, PDFont font, float size) throws IOException {
            return font.getStringWidth(clean(value)) / 1000f * size;
        }

        /** The largest size, no bigger than {@code preferred}, at which the value fits. */
        private float fit(String value, PDFont font, float preferred, float maxWidth) throws IOException {
            float natural = width(value, font, preferred);
            return natural <= maxWidth ? preferred : preferred * maxWidth / natural;
        }

        /** Greedy word wrap; a single word wider than the column is broken between characters. */
        private List<String> wrap(String value, PDFont font, float size, float maxWidth) {
            try {
                List<String> lines = new ArrayList<>();
                StringBuilder line = new StringBuilder();
                for (String word : clean(value).trim().split(" +")) {
                    String candidate = line.isEmpty() ? word : line + " " + word;
                    if (width(candidate, font, size) <= maxWidth) {
                        line.setLength(0);
                        line.append(candidate);
                        continue;
                    }
                    if (!line.isEmpty()) {
                        lines.add(line.toString());
                        line.setLength(0);
                    }
                    for (int offset = 0; offset < word.length(); ) {
                        int next = offset + Character.charCount(word.codePointAt(offset));
                        String piece = word.substring(offset, next);
                        if (!line.isEmpty() && width(line + piece, font, size) > maxWidth) {
                            lines.add(line.toString());
                            line.setLength(0);
                        }
                        line.append(piece);
                        offset = next;
                    }
                }
                lines.add(line.toString());
                return lines;
            } catch (IOException e) {
                throw new IllegalStateException("Failed to measure payslip text.", e);
            }
        }

        private void rule(float from, float to, float fromTop, Color color, float thickness) throws IOException {
            content.setStrokingColor(color);
            content.setLineWidth(thickness);
            content.moveTo(from, y(fromTop));
            content.lineTo(to, y(fromTop));
            content.stroke();
        }

        private void dashed(float from, float to, float fromTop) throws IOException {
            content.setLineDashPattern(new float[] {2.5f, 2.5f}, 0);
            rule(from, to, fromTop, SILVER, 0.8f);
            content.setLineDashPattern(new float[0], 0);
        }

        private void fill(float x, float fromTop, float width, float height, Color color) throws IOException {
            content.setNonStrokingColor(color);
            content.addRect(x, y(fromTop + height), width, height);
            content.fill();
        }

        /** A rounded rectangle, filled and/or outlined. */
        private void box(float x, float fromTop, float width, float height, float radius, Color fillColor, Color stroke)
                throws IOException {
            float bottom = y(fromTop + height);
            float upper = y(fromTop);
            float right = x + width;
            float k = radius * 0.5523f;
            content.moveTo(x + radius, bottom);
            content.lineTo(right - radius, bottom);
            content.curveTo(right - radius + k, bottom, right, bottom + radius - k, right, bottom + radius);
            content.lineTo(right, upper - radius);
            content.curveTo(right, upper - radius + k, right - radius + k, upper, right - radius, upper);
            content.lineTo(x + radius, upper);
            content.curveTo(x + radius - k, upper, x, upper - radius + k, x, upper - radius);
            content.lineTo(x, bottom + radius);
            content.curveTo(x, bottom + radius - k, x + radius - k, bottom, x + radius, bottom);
            content.closePath();
            content.setLineWidth(0.8f);
            if (stroke != null) {
                content.setStrokingColor(stroke);
            }
            if (fillColor != null) {
                content.setNonStrokingColor(fillColor);
                content.fillAndStroke();
            } else {
                content.stroke();
            }
        }

        // ---- values ----

        private String periodLabel() {
            return Month.of(payslip.periodMonth()).getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + payslip.periodYear();
        }

        private String date(LocalDate value) {
            return value == null ? NOT_AVAILABLE : DATE.format(value);
        }

        private String orNotAvailable(String value) {
            return value == null || value.isBlank() ? NOT_AVAILABLE : value;
        }

        /** Line breaks, tabs and other control characters cannot be drawn; they become spaces. */
        private String clean(String value) {
            return value == null ? "-" : value.replaceAll("\\p{Cntrl}", " ");
        }
    }

    private record Cell(List<String> label, String amount) { }
}

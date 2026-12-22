package com.staffbook.payroll;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class PdfTest {
  /** Every cross-reference entry must point at the start of its object. */
  private static int checkOffsets(String pdf) {
    var entries = Pattern.compile("(\\d{10}) 00000 n ").matcher(pdf);
    int n = 0;
    while (entries.find()) assertTrue(pdf.startsWith(++n + " 0 obj", Integer.parseInt(entries.group(1))), "object " + n);
    int xref = Integer.parseInt(pdf.replaceAll("(?s).*startxref\\n(\\d+)\\n%%EOF\\n$", "$1"));
    assertTrue(pdf.startsWith("xref", xref));
    return n;
  }

  @Test
  void onePage() {
    String pdf = new String(Pdf.of(List.of("# Payslip", "Name (a\\b) \u0905")), StandardCharsets.ISO_8859_1);
    assertTrue(pdf.startsWith("%PDF-1.4"));
    assertTrue(pdf.contains("(Payslip) Tj") && pdf.contains("(Name \\(a\\\\b\\) ?) Tj"), pdf);
    assertEquals(6, checkOffsets(pdf));
  }

  @Test
  void longTextGoesOnMorePages() {
    String pdf = new String(Pdf.of(Collections.nCopies(120, "line")), StandardCharsets.ISO_8859_1);
    assertTrue(pdf.contains("/Count 3"));
    assertEquals(10, checkOffsets(pdf));
  }
}

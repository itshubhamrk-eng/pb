package com.staffbook.payroll;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Writes plain-text A4 pages as a PDF. Uses the fonts built into every PDF reader, so only Latin letters show. */
final class Pdf {
  private static final int LINES_PER_PAGE = 50;

  /** Lines starting with "# " are headings. */
  static byte[] of(List<String> lines) {
    var objects = new ArrayList<String>();
    int pages = Math.max(1, (lines.size() + LINES_PER_PAGE - 1) / LINES_PER_PAGE);
    var kids = new StringBuilder();
    for (int i = 0; i < pages; i++) kids.append(5 + 2 * i).append(" 0 R ");
    objects.add("<< /Type /Catalog /Pages 2 0 R >>");
    objects.add("<< /Type /Pages /Kids [" + kids + "] /Count " + pages + " >>");
    objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Courier /Encoding /WinAnsiEncoding >>");
    objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>");
    for (int i = 0; i < pages; i++) {
      var text = new StringBuilder("BT\n50 790 Td\n");
      for (String line : lines.subList(Math.min(lines.size(), i * LINES_PER_PAGE), Math.min(lines.size(), (i + 1) * LINES_PER_PAGE))) {
        boolean heading = line.startsWith("# ");
        text.append(heading ? "/F2 16 Tf 24 TL (" : "/F1 10 Tf 14 TL (").append(escape(heading ? line.substring(2) : line))
            .append(") Tj T*\n");
      }
      text.append("ET");
      objects.add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents " + (6 + 2 * i)
          + " 0 R /Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> >>");
      objects.add("<< /Length " + text.length() + " >>\nstream\n" + text + "\nendstream");
    }
    // Every character is one byte in Latin-1, so string positions are byte offsets.
    var out = new StringBuilder("%PDF-1.4\n");
    var xref = new StringBuilder("xref\n0 " + (objects.size() + 1) + "\n0000000000 65535 f \n");
    for (int i = 0; i < objects.size(); i++) {
      xref.append(String.format("%010d 00000 n \n", out.length()));
      out.append(i + 1).append(" 0 obj\n").append(objects.get(i)).append("\nendobj\n");
    }
    int start = out.length();
    out.append(xref).append("trailer\n<< /Size ").append(objects.size() + 1).append(" /Root 1 0 R >>\nstartxref\n")
        .append(start).append("\n%%EOF\n");
    return out.toString().getBytes(StandardCharsets.ISO_8859_1);
  }

  private static String escape(String line) {
    var out = new StringBuilder();
    for (char c : line.toCharArray()) {
      if (c == '\\' || c == '(' || c == ')') out.append('\\').append(c);
      else out.append(c < 32 || (c > 126 && c < 161) || c > 255 ? '?' : c);
    }
    return out.toString();
  }
}

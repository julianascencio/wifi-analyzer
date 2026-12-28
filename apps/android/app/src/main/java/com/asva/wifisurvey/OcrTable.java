package com.asva.wifisurvey;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Lay out an editable OCR preview. Geometry alone controls grouping. No field inference. */
final class OcrTable {
    static final int MAX_LINES = 1536, MAX_ROW = 2048, MAX_CHARS = 256 * 1024;

    private OcrTable() { }

    static final class Line {
        final String text;
        final int left, top, right, bottom;

        Line(String text, int left, int top, int right, int bottom) {
            this.text = text;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        // Twice the vertical centre. Long arithmetic keeps extreme coordinates from wrapping.
        private long center() { return (long) top + bottom; }

        private boolean aligned(Line other) {
            long height = Math.min((long) bottom - top, (long) other.bottom - other.top);
            long overlap = (long) Math.min(bottom, other.bottom) - Math.max(top, other.top);
            // Require at least half the shorter line to overlap and centres within half its height.
            if (height <= 0 || 2 * overlap < height || Math.abs(center() - other.center()) > height)
                return false;
            long width = Math.min((long) right - left, (long) other.right - other.left);
            long shared = (long) Math.min(right, other.right) - Math.max(left, other.left);
            // Allow a little OCR box padding. Stacked text in one column stays on separate lines.
            return width > 0 && 8 * shared <= width;
        }
    }

    static String rows(List<Line> lines) {
        if (lines == null || lines.isEmpty()) return "";
        if (lines.size() > MAX_LINES) throw tooLarge();
        List<Line> sorted = new ArrayList<>();
        long size = 0;
        for (Line line : lines) {
            if (line == null || line.text == null) continue;
            size += line.text.length();
            if (line.text.length() > MAX_ROW || size > MAX_CHARS) throw tooLarge();
            if (!line.text.trim().isEmpty()) sorted.add(line);
        }
        sorted.sort(Comparator.comparingLong(Line::center).thenComparingInt(line -> line.left));
        StringBuilder text = new StringBuilder();
        List<Line> row = new ArrayList<>();
        for (Line line : sorted) {
            boolean separate = line.text.indexOf('\n') >= 0 || line.text.indexOf('\r') >= 0
                || line.text.indexOf('\t') >= 0;
            // Check every column to avoid chaining slight offsets into the following row.
            if (separate || !fits(row, line)) append(text, row);
            row.add(line);
            if (separate) append(text, row);
        }
        append(text, row);
        return text.toString();
    }

    private static boolean fits(List<Line> row, Line next) {
        for (Line previous : row) if (!previous.aligned(next)) return false;
        return true;
    }

    private static void append(StringBuilder text, List<Line> row) {
        if (row.isEmpty()) return;
        row.sort(Comparator.comparingInt(line -> line.left));
        if (text.length() > 0) text.append('\n');
        int start = text.length();
        for (Line line : row) {
            if (text.length() > start) text.append('\t');
            text.append(line.text.trim().replace("\r\n", "\n").replace('\r', '\n'));
            if (text.length() - start > MAX_ROW || text.length() > MAX_CHARS) throw tooLarge();
        }
        row.clear();
    }

    private static IllegalArgumentException tooLarge() {
        // Never silently truncate a row or omit a cell that could change the apparent columns.
        return new IllegalArgumentException("Too much text. Crop the screenshot to the client list and retry.");
    }
}

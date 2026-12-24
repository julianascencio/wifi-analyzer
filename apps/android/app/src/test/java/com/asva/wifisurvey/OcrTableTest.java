package com.asva.wifisurvey;

import static org.junit.Assert.*;
import com.asva.wifisurvey.OcrTable.Line;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

/** Synthetic OCR output only. No images, router access, Android APIs or OCR runtime. */
public class OcrTableTest {
    @Test public void restoresColumnsFromShuffledBlocksWithDifferentFontSizes() {
        List<Line> cells = Arrays.asList(
            new Line("192.0.2.21", 282, 64, 409, 86),
            new Line("192.0.2.20", 281, 33, 402, 51),
            new Line("IP", 281, 5, 314, 22),
            new Line("Host name", 11, 0, 144, 27),
            new Line("Office printer", 11, 62, 191, 82),
            new Line("Salón TV", 12, 31, 135, 57));
        String expected = "Host name\tIP\nSalón TV\t192.0.2.20\nOffice printer\t192.0.2.21";
        assertEquals(expected, OcrTable.rows(cells));
        assertEquals("192.0.2.21", cells.get(0).text);
        Collections.reverse(cells);
        assertEquals(expected, OcrTable.rows(cells));
    }

    @Test public void keepsSeparateRowsInsteadOfPairingAdjacentOrMissingCells() {
        assertEquals("Kitchen\n192.0.2.7\nOffice\nPrinter\t192.0.2.9", OcrTable.rows(Arrays.asList(
            new Line("192.0.2.7", 181, 25, 300, 45),
            new Line("Kitchen", 10, 5, 130, 25),
            new Line("Office", 10, 60, 130, 78),
            new Line("Printer", 10, 84, 130, 105),
            new Line("192.0.2.9", 181, 85, 300, 109))));
    }

    @Test public void avoidsBridgingRowsThroughOffsetsOrAnOversizedTextBox() {
        assertEquals("A\tB\nC", OcrTable.rows(Arrays.asList(
            new Line("A", 0, 10, 50, 30),
            new Line("B", 80, 18, 110, 38),
            new Line("C", 140, 25, 180, 45))));
        assertEquals("Upper\nTall heading\nLower", OcrTable.rows(Arrays.asList(
            new Line("Upper", 100, 10, 200, 30),
            new Line("Tall heading", 0, 0, 70, 100),
            new Line("Lower", 100, 70, 200, 90))));
    }

    @Test public void preservesRecognizedContentsAndExplicitLineBreaks() {
        assertEquals("H0st #1\t192.O.2.l\nDevice\nStatus\nPanel\tColumns", OcrTable.rows(Arrays.asList(
            new Line("192.O.2.l", 99, 2, 220, 22),
            new Line(" H0st #1 ", 0, 1, 100, 21),
            new Line("Device\r\nStatus", 0, 11, 55, 24),
            new Line("Panel\tColumns", 70, 12, 90, 26))));
    }

    @Test public void keepsOverlappingColumnsAndInvalidGeometrySeparate() {
        assertEquals("Caption\nSecond\nNo bounds\nNext", OcrTable.rows(Arrays.asList(
            new Line("Caption", 10, 10, 120, 26),
            new Line("Second", 10, 15, 105, 31),
            new Line("No bounds", 130, 25, 130, 25),
            new Line("Next", 180, 18, 300, 32))));
        assertEquals("Upper\nLower", OcrTable.rows(Arrays.asList(
            new Line("Lower", 0, Integer.MAX_VALUE - 10, 20, Integer.MAX_VALUE),
            new Line("Upper", 50, Integer.MIN_VALUE, 90, Integer.MIN_VALUE + 10))));
    }

    @Test public void ignoresEmptyDetectionsAndReturnsEmptyPreview() {
        assertEquals("", OcrTable.rows(null));
        assertEquals("", OcrTable.rows(Arrays.asList(null, new Line(null, 0, 0, 1, 1),
            new Line("   ", 0, 0, 8, 8))));
    }

    @Test public void failsClosedOnCellCountRowOrTotalSizeLimits() {
        Line cell = new Line("Text", 0, 0, 20, 10);
        assertThrows(IllegalArgumentException.class,
            () -> OcrTable.rows(Collections.nCopies(OcrTable.MAX_LINES + 1, cell)));
        assertThrows(IllegalArgumentException.class, () -> OcrTable.rows(Arrays.asList(
            new Line("a".repeat(OcrTable.MAX_ROW), 40, 0, 80, 10), cell)));
        List<Line> many = new ArrayList<>();
        for (int i = 0; i < OcrTable.MAX_CHARS / OcrTable.MAX_ROW; i++) {
            many.add(new Line("X".repeat(OcrTable.MAX_ROW), 0, i * 10, 100, i * 10 + 10));
        }
        // The text alone fits. Counting actual row separators pushes it over the ceiling.
        assertThrows(IllegalArgumentException.class, () -> OcrTable.rows(many));
    }
}

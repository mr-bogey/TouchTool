package top.bogey.touch_tool.utils.image;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ColorPatternUtilTest {

    @Test
    public void parsesSingleFirstColor() {
        ColorPatternUtil.Pattern pattern = ColorPatternUtil.parse("#FF0000");

        assertEquals(1, pattern.size());
        assertEquals(0xFF, (pattern.colors()[0] >> 16) & 0xFF);
        assertEquals(0, pattern.offsets().length);
    }

    @Test
    public void parsesOffsetsInOrder() {
        ColorPatternUtil.Pattern pattern = ColorPatternUtil.parse("#FF0000\n10,0,#00FF00\n0,10,#0000FF");

        assertEquals(3, pattern.size());
        assertArrayEquals(new int[]{10, 0, 0, 10}, pattern.offsets());
        assertEquals(0xFF, (pattern.colors()[1] >> 8) & 0xFF);
        assertEquals(0xFF, pattern.colors()[2] & 0xFF);
    }

    @Test
    public void acceptsPlainHexAndAlphaHex() {
        ColorPatternUtil.Pattern pattern = ColorPatternUtil.parse("00FF00\n-5,-5,#80FF0000");

        assertEquals(2, pattern.size());
        assertEquals(0xFF00FF00, pattern.colors()[0]);
        assertEquals(0xFFFF0000, pattern.colors()[1]);
        assertArrayEquals(new int[]{-5, -5}, pattern.offsets());
    }

    @Test
    public void acceptsFullWidthCommaAndSpaces() {
        ColorPatternUtil.Pattern pattern = ColorPatternUtil.parse("#FF0000\n1，2， #00FF00");

        assertTrue(pattern != null);
        assertArrayEquals(new int[]{1, 2}, pattern.offsets());
    }

    @Test
    public void rejectsBrokenLines() {
        assertNull(ColorPatternUtil.parse(null));
        assertNull(ColorPatternUtil.parse(""));
        assertNull(ColorPatternUtil.parse("#FF0000\n10,0"));
        assertNull(ColorPatternUtil.parse("#FF0000\nx,0,#00FF00"));
        assertNull(ColorPatternUtil.parse("#FF00"));
    }

    @Test
    public void emptyLinesAreIgnored() {
        ColorPatternUtil.Pattern pattern = ColorPatternUtil.parse("\n#FF0000\n\n0,1,#00FF00\n");

        assertEquals(2, pattern.size());
    }
}

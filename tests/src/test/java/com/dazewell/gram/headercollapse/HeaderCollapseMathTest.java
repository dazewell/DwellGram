package com.dazewell.gram.headercollapse;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class HeaderCollapseMathTest {

    @Test
    public void partRunsInsideItsWindow() {
        assertEquals(0f, HeaderCollapseMath.part(.2f, .4f, .8f), 0f);
        assertEquals(.5f, HeaderCollapseMath.part(.6f, .4f, .8f), .001f);
        assertEquals(1f, HeaderCollapseMath.part(1f, .4f, .8f), 0f);
    }

    @Test
    public void bothFitUncut() {
        assertArrayEquals(new int[]{100, 80}, HeaderCollapseMath.share(300, 100, 80, 10, 60));
        assertArrayEquals(new int[]{100, 80}, HeaderCollapseMath.share(190, 100, 80, 10, 60));
    }

    @Test
    public void statusShortensBeforeTheName() {
        assertArrayEquals(new int[]{200, 90}, HeaderCollapseMath.share(300, 200, 150, 10, 60));
    }

    @Test
    public void nameShortensOnceTheStatusIsAtItsMinimum() {
        assertArrayEquals(new int[]{230, 60}, HeaderCollapseMath.share(300, 400, 150, 10, 60));
        // a status shorter than the minimum takes only what it needs
        assertArrayEquals(new int[]{250, 40}, HeaderCollapseMath.share(300, 400, 40, 10, 60));
    }

    @Test
    public void withoutAStatusTheNameTakesTheLine() {
        assertArrayEquals(new int[]{300, 0}, HeaderCollapseMath.share(300, 400, 0, 10, 60));
    }

    @Test
    public void neverNegative() {
        assertArrayEquals(new int[]{0, 30}, HeaderCollapseMath.share(40, 400, 150, 10, 60));
        assertArrayEquals(new int[]{0, 0}, HeaderCollapseMath.share(-5, 400, 150, 10, 60));
        assertArrayEquals(new int[]{0, 0}, HeaderCollapseMath.share(-5, 400, 0, 10, 60));
    }
}

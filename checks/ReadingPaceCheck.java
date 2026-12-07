package com.mjreader;

public final class ReadingPaceCheck {
    public static void main(String[] args) {
        ReadingPace pace = new ReadingPace(0, 0);
        check(pace.wordsPerMinute() == 250 && pace.minutesLeft(501) == 3, "Default estimate");
        pace.restart(0, 0);
        check(pace.advance(80, 30_000, true) && !pace.personalized(), "One short sample keeps the default");
        check(pace.advance(160, 60_000, true) && pace.personalized(), "Learn from sufficient reading");
        check(pace.wordsPerMinute() == 160 && pace.minutesLeft(321) == 3, "Personal estimate");
        check(!pace.advance(720, 61_000, true), "Reject a quick skip");
        check(!pace.advance(780, 300_000, false), "Reject time away from reading");
        check(!pace.advance(760, 305_000, false), "Ignore a backward move");
        check(pace.words() == 160 && pace.millis() == 60_000, "Discard ineligible samples");
        pace.restart(-1, 310_000);
        check(!pace.advance(900, 340_000, false), "Start a new interval after focus loss or a jump");
        check(!pace.advance(910, 346_000, false), "Keep small scroll movements pending");
        check(pace.advance(940, 352_000, false), "Combine small settled scroll movements");
        check(pace.wordsPerMinute() == 167, "Smooth a change in reading speed");
        ReadingPace restored = new ReadingPace(pace.words(), pace.millis());
        check(restored.wordsPerMinute() == 167 && !restored.advance(5_000, 1_000, false), "Restore the estimate, never the active interval");
        check(new ReadingPace(160, -1).wordsPerMinute() == 250, "Ignore invalid saved state");
        ReadingPace spread = new ReadingPace(0, 0);
        spread.restart(0, 0);
        check(spread.advance(600, 180_000, true) && spread.wordsPerMinute() == 200, "Give a dense spread time to read");
        check(!spread.advance(1_200, 360_000, false), "Keep the shorter scroll idle limit");
        ReadingPace slower = new ReadingPace(0, 0);
        slower.restart(0, 0);
        check(slower.advance(240, 180_000, true) && slower.wordsPerMinute() == 80, "Accept a deliberate pace on a long page");
        System.out.println("Personal reading pace, sample filtering and persistence checks passed");
    }

    private static void check(boolean passed, String reason) {
        if (!passed) throw new AssertionError(reason);
    }
}

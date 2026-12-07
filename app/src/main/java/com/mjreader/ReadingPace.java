package com.mjreader;

/** Estimates active reading time from settled advances in ordinary text reading. */
final class ReadingPace {
    static final int DEFAULT_WPM = 250;
    private static final int MIN_WPM = 45;
    private static final int MAX_WPM = 650;
    private static final int MIN_SAMPLE_WORDS = 20;
    private static final int MIN_SAMPLE_MILLIS = 8_000;
    private static final int SCROLL_IDLE_MILLIS = 120_000;
    private static final int PAGE_IDLE_MILLIS = 240_000;
    private static final int HISTORY_WORDS = 1200;
    private static final int MAX_STORED_WORDS = HISTORY_WORDS + MAX_WPM * PAGE_IDLE_MILLIS / 60_000 + MIN_SAMPLE_WORDS;

    private int words, millis;
    private int startWord = -1, lastWord;
    private long startTime, lastTime;

    ReadingPace(int words, int millis) {
        if (words > 0 && words <= MAX_STORED_WORDS && validSpeed(words, millis)) {
            this.words = words;
            this.millis = millis;
        }
    }

    void restart(int word, long now) {
        startWord = lastWord = word;
        startTime = lastTime = now;
    }

    boolean advance(int word, long now, boolean pageTurn) {
        int step = word - lastWord;
        long interval = now - lastTime;
        // A dense viewport or two-page spread legitimately takes longer than a scroll step.
        long idleLimit = pageTurn ? Math.min(PAGE_IDLE_MILLIS, Math.max(SCROLL_IDLE_MILLIS, step * 800L)) : SCROLL_IDLE_MILLIS;
        if (startWord < 0 || step < 0 || interval > idleLimit || interval < 0
                || (step >= MIN_SAMPLE_WORDS && step * 60_000L > interval * MAX_WPM)) {
            restart(word, now);
            return false;
        }
        if (step == 0) return false;
        lastWord = word;
        lastTime = now;
        int sampleWords = word - startWord;
        long sampleMillis = now - startTime;
        if (sampleWords < MIN_SAMPLE_WORDS || sampleMillis < MIN_SAMPLE_MILLIS) return false;
        restart(word, now);
        if (!validSpeed(sampleWords, sampleMillis)) return false;
        if (words > HISTORY_WORDS) {
            millis = (int) (millis * (long) HISTORY_WORDS / words);
            words = HISTORY_WORDS;
        }
        words += sampleWords;
        millis += (int) sampleMillis;
        return true;
    }

    int words() { return words; }
    int millis() { return millis; }
    boolean personalized() { return words >= 150 && millis >= 30_000; }
    int wordsPerMinute() { return personalized() ? (int) Math.round(60_000.0 * words / millis) : DEFAULT_WPM; }
    int minutesLeft(int remainingWords) {
        return Math.max(1, (int) Math.ceil(remainingWords / (double) wordsPerMinute()));
    }

    private static boolean validSpeed(int words, long millis) {
        return millis > 0 && words * 60_000L >= millis * MIN_WPM && words * 60_000L <= millis * MAX_WPM;
    }
}

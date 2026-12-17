package com.sidalchemist.v2.core;

/** How the arranger treats a song. */
public enum Style {
    CLASSIC("Classic", "Close to version 2.0", 1.0),
    SYMPHONY("Symphony", "Full, warm and spacious", 1.25),
    GAME_LOADER("1980s game loader", "Bubbling arpeggios, dry and punchy", 0.35),
    DEMOSCENE("Demoscene party", "Echoes, sweeps and arpeggios", 0.8),
    MUSIC_BOX("Music box", "Delicate bells, no drums", 1.7);

    public final String label, hint;
    final double reverb;

    Style(String label, String hint, double reverb) {
        this.label = label;
        this.hint = hint;
        this.reverb = reverb;
    }

    @Override
    public String toString() {
        return label + " – " + hint;
    }
}

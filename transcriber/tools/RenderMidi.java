import com.sidalchemist.v2.core.Midi;
import com.sidalchemist.v2.core.Mp3;
import com.sidalchemist.v2.core.Orchestrator;
import com.sidalchemist.v2.core.Renderer;
import com.sidalchemist.v2.core.Song;
import com.sidalchemist.v2.core.Style;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;

/** Renders a MIDI file through SID Alchemist V2's eight-SID orchestra: RenderMidi in.mid out.mp3 [STYLE]. */
public class RenderMidi {
    public static void main(String[] args) throws Exception {
        Song song = Midi.parse(Files.readAllBytes(new File(args[0]).toPath()));
        Style style = args.length > 2 ? Style.valueOf(args[2]) : Style.SYMPHONY;
        Orchestrator.Result r = Orchestrator.arrange(song, style, true);
        File wav = File.createTempFile("render", ".wav");
        try {
            if (!Renderer.render(r, Renderer.MIXED, wav, null)) throw new IllegalStateException("cancelled");
            try (OutputStream out = new FileOutputStream(args[1])) {
                Mp3.fromWav(wav, out);
            }
        } finally {
            wav.delete();
        }
        for (Song.Part p : song.parts) System.out.println(p.name + ": " + p.notes.size() + " notes");
    }
}

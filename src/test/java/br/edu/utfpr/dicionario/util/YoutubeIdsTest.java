package br.edu.utfpr.dicionario.util;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class YoutubeIdsTest {

    private static final Optional<String> ID = Optional.of("abc123DEF45");

    @Test
    void aceitaOIdPuro() {
        assertEquals(ID, YoutubeIds.extract("abc123DEF45"));
        assertEquals(ID, YoutubeIds.extract("  abc123DEF45 "));
        assertEquals(Optional.of("a-b_c-d_e-f"), YoutubeIds.extract("a-b_c-d_e-f"));
    }

    @Test
    void extraiDosFormatosDeEndereco() {
        for (String url : new String[]{
                "https://youtu.be/abc123DEF45",
                "https://youtu.be/abc123DEF45?si=xyz",
                "https://www.youtube.com/watch?v=abc123DEF45",
                "https://www.youtube.com/watch?v=abc123DEF45&t=30s",
                "https://www.youtube.com/watch?feature=share&v=abc123DEF45",
                "http://youtube.com/watch?v=abc123DEF45",
                "https://m.youtube.com/watch?v=abc123DEF45",
                "youtube.com/watch?v=abc123DEF45",
                "https://www.youtube.com/embed/abc123DEF45",
                "https://www.youtube-nocookie.com/embed/abc123DEF45?rel=0",
                "https://www.youtube.com/shorts/abc123DEF45",
                "https://www.youtube.com/live/abc123DEF45"}) {
            assertEquals(ID, YoutubeIds.extract(url), url);
        }
    }

    @Test
    void recusaOQueNaoEVideoDoYoutube() {
        for (String invalido : new String[]{
                null, "", "   ", "curto", "abc123DEF456", "abc 123DEF4",
                "https://vimeo.com/abc123DEF45",
                "https://youtube.com.exemplo.com/watch?v=abc123DEF45",
                "https://exemplo.com/?u=https://youtu.be/abc123DEF45",
                "https://www.youtube.com/watch?v=curto",
                "https://www.youtube.com/watch?v=abc123DEF456",
                "https://www.youtube.com/channel/abc123DEF45"}) {
            assertEquals(Optional.empty(), YoutubeIds.extract(invalido), String.valueOf(invalido));
        }
    }
}

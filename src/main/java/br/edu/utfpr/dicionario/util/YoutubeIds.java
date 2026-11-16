package br.edu.utfpr.dicionario.util;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Extrai o id de um vídeo do YouTube: o banco guarda só o id, nunca o endereço. */
public final class YoutubeIds {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    /** youtu.be/ID, youtube.com/watch?v=ID, /embed/ID, /shorts/ID, /live/ID (com ou sem www, m, -nocookie). */
    private static final Pattern URL = Pattern.compile(
            "^(?:https?://)?(?:(?:www|m)[.])?"
                    + "(?:youtu[.]be/|youtube(?:-nocookie)?[.]com/(?:watch[?](?:[^#]*&)?v=|embed/|shorts/|live/))"
                    + "([A-Za-z0-9_-]{11})(?:[?&#/].*)?$");

    private YoutubeIds() {
    }

    /** @param value endereço do YouTube ou o próprio id de 11 caracteres */
    public static Optional<String> extract(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String text = value.strip();
        if (ID.matcher(text).matches()) {
            return Optional.of(text);
        }
        Matcher matcher = URL.matcher(text);
        return matcher.matches() ? Optional.of(matcher.group(1)) : Optional.empty();
    }
}

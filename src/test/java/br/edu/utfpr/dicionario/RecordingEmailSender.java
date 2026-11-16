package br.edu.utfpr.dicionario;

import br.edu.utfpr.dicionario.service.EmailSender;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Substitui o envio de e-mail nos testes: guarda os links para o teste conferir e usar. */
@Component
@Primary
public class RecordingEmailSender implements EmailSender {

    private final Map<String, List<String>> linksByEmail = new ConcurrentHashMap<>();

    @Override
    public void sendVerification(String toEmail, String name, String link) {
        linksByEmail.computeIfAbsent(toEmail, k -> new CopyOnWriteArrayList<>()).add(link);
    }

    public List<String> linksFor(String email) {
        return linksByEmail.getOrDefault(email, List.of());
    }

    /** Token do link mais recente enviado para o e-mail. */
    public String lastTokenFor(String email) {
        List<String> links = linksFor(email);
        String last = links.get(links.size() - 1);
        return last.substring(last.indexOf("token=") + "token=".length());
    }
}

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

    private final Map<String, List<String>> receivedByEmail = new ConcurrentHashMap<>();
    private volatile boolean failContributionEmails;

    @Override
    public void sendContributionReceived(String toEmail, String name, String term, String senseTitle) {
        if (failContributionEmails) {
            throw new IllegalStateException("falha simulada no envio");
        }
        receivedByEmail.computeIfAbsent(toEmail, k -> new CopyOnWriteArrayList<>()).add(term + " | " + senseTitle);
    }

    private final Map<String, List<String>> statusByEmail = new ConcurrentHashMap<>();

    @Override
    public void sendContributionStatus(String toEmail, String name, String term, String senseTitle,
                                       String status, String reviewNote) {
        if (failContributionEmails) {
            throw new IllegalStateException("falha simulada no envio");
        }
        statusByEmail.computeIfAbsent(toEmail, k -> new CopyOnWriteArrayList<>())
                .add(status + " | " + term + " | " + senseTitle + (reviewNote == null ? "" : " | " + reviewNote));
    }

    /** Avisos de mudança de status, no formato "STATUS | termo | título[ | observação]". */
    public List<String> contributionStatusFor(String email) {
        return statusByEmail.getOrDefault(email, List.of());
    }

    /** Avisos de "sugestão recebida" enviados para o e-mail, no formato "termo | título". */
    public List<String> contributionsReceivedFor(String email) {
        return receivedByEmail.getOrDefault(email, List.of());
    }

    /** Faz os avisos de contribuição falharem, para testar que a falha não desfaz a gravação. */
    public void failContributionEmails(boolean fail) {
        this.failContributionEmails = fail;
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

package br.edu.utfpr.dicionario.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sesv2.SesV2Client;

/** Envio real pelo Amazon SES. Ativo quando EMAIL_PROVIDER=ses (configurado pelo template SAM). */
@Component
@ConditionalOnProperty(name = "app.email.provider", havingValue = "ses")
public class SesEmailSender implements EmailSender {

    private static final String SUBJECT = "Confirme seu e-mail - Dicionário de Palavras Polissêmicas";

    private static final String CONTRIBUTION_RECEIVED_SUBJECT =
            "Recebemos sua sugestão - Dicionário de Palavras Polissêmicas";

    private static final String SUBJECT_SUFFIX = " - Dicionário de Palavras Polissêmicas";

    private final SesV2Client ses;
    private final String from;

    @Autowired
    public SesEmailSender(@Value("${app.aws.region}") String region, @Value("${app.email.from:}") String from) {
        this(SesV2Client.builder()
                .region(Region.of(region))
                .httpClient(UrlConnectionHttpClient.create())
                .build(), from);
    }

    SesEmailSender(SesV2Client ses, String from) {
        if (from == null || from.isBlank()) {
            throw new IllegalStateException("Remetente não configurado: defina EMAIL_FROM.");
        }
        this.ses = ses;
        this.from = from;
    }

    @Override
    public void sendVerification(String toEmail, String name, String link) {
        // Frases curtas e diretas: o público tem o português como segunda língua.
        String text = "Olá, " + name + "!\n\n"
                + "Para confirmar seu e-mail, abra este link:\n" + link + "\n\n"
                + "O link vale por 24 horas.\n"
                + "Se você não criou uma conta, ignore este e-mail.";
        String html = "<p>Olá, " + HtmlUtils.htmlEscape(name) + "!</p>"
                + "<p>Para confirmar seu e-mail, clique no link:</p>"
                + "<p><a href=\"" + HtmlUtils.htmlEscape(link) + "\">Confirmar meu e-mail</a></p>"
                + "<p>O link vale por 24 horas.</p>"
                + "<p>Se você não criou uma conta, ignore este e-mail.</p>";

        send(toEmail, SUBJECT, text, html);
    }

    @Override
    public void sendContributionReceived(String toEmail, String name, String term, String senseTitle) {
        String text = "Olá, " + name + "!\n\n"
                + "Recebemos sua sugestão para o dicionário.\n\n"
                + "Palavra: " + term + "\n"
                + "Sentido: " + senseTitle + "\n\n"
                + "A equipe vai analisar. Você recebe outro e-mail quando houver resposta.\n\n"
                + "Obrigado por ajudar!";
        String html = "<p>Olá, " + HtmlUtils.htmlEscape(name) + "!</p>"
                + "<p>Recebemos sua sugestão para o dicionário.</p>"
                + "<p>Palavra: <strong>" + HtmlUtils.htmlEscape(term) + "</strong><br>"
                + "Sentido: <strong>" + HtmlUtils.htmlEscape(senseTitle) + "</strong></p>"
                + "<p>A equipe vai analisar. Você recebe outro e-mail quando houver resposta.</p>"
                + "<p>Obrigado por ajudar!</p>";
        send(toEmail, CONTRIBUTION_RECEIVED_SUBJECT, text, html);
    }

    @Override
    public void sendContributionStatus(String toEmail, String name, String term, String senseTitle,
                                       String status, String reviewNote) {
        String subject;
        String message;
        switch (status) {
            case "APPROVED" -> {
                subject = "Sua sugestão foi aprovada";
                message = "Sua sugestão foi aprovada e já aparece no dicionário.";
            }
            case "IN_RECORDING" -> {
                subject = "Sua sugestão foi aceita";
                message = "Sua sugestão foi aceita. A equipe vai gravar o vídeo em Libras. "
                        + "Você recebe outro e-mail quando ela for publicada.";
            }
            case "REJECTED" -> {
                subject = "Sua sugestão não foi aprovada";
                message = "Sua sugestão não foi aprovada.";
            }
            default -> throw new IllegalArgumentException("Status sem e-mail: " + status);
        }
        String greeting = name == null || name.isBlank() ? "Olá!" : "Olá, " + name + "!";
        String noteLabel = "REJECTED".equals(status) ? "Motivo: " : "Observação da equipe: ";

        String text = greeting + "\n\n"
                + message + "\n\n"
                + "Palavra: " + term + "\n"
                + "Sentido: " + senseTitle + "\n"
                + (reviewNote == null ? "" : "\n" + noteLabel + reviewNote + "\n")
                + "\nObrigado por ajudar!";
        String html = "<p>" + HtmlUtils.htmlEscape(greeting) + "</p>"
                + "<p>" + HtmlUtils.htmlEscape(message) + "</p>"
                + "<p>Palavra: <strong>" + HtmlUtils.htmlEscape(term) + "</strong><br>"
                + "Sentido: <strong>" + HtmlUtils.htmlEscape(senseTitle) + "</strong></p>"
                + (reviewNote == null ? "" : "<p>" + noteLabel + HtmlUtils.htmlEscape(reviewNote) + "</p>")
                + "<p>Obrigado por ajudar!</p>";
        send(toEmail, subject + SUBJECT_SUFFIX, text, html);
    }

    private void send(String toEmail, String subject, String text, String html) {
        ses.sendEmail(request -> request
                .fromEmailAddress(from)
                .destination(d -> d.toAddresses(toEmail))
                .content(c -> c.simple(m -> m
                        .subject(s -> s.data(subject).charset("UTF-8"))
                        .body(b -> b
                                .text(t -> t.data(text).charset("UTF-8"))
                                .html(h -> h.data(html).charset("UTF-8"))))));
    }
}

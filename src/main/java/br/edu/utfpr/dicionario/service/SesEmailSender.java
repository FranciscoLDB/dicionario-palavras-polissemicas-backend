package br.edu.utfpr.dicionario.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sesv2.SesV2Client;

/**
 * Envio pelo Amazon SES. Ativo quando EMAIL_PROVIDER=ses. Desde 19/11/2026 o ambiente
 * dev usa o Resend (ver ResendEmailSender); este fica como alternativa.
 */
@Component
@ConditionalOnProperty(name = "app.email.provider", havingValue = "ses")
public class SesEmailSender extends TemplatedEmailSender {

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
    protected void send(String toEmail, String subject, String text, String html) {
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

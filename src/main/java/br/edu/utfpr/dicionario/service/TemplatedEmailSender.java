package br.edu.utfpr.dicionario.service;

import org.springframework.web.util.HtmlUtils;

/**
 * Textos dos e-mails do sistema (assunto, texto puro e HTML). Cada provedor de envio
 * (Resend, SES) só implementa {@link #send}. Frases curtas e diretas: o público tem o
 * português como segunda língua. Todo dado vindo de usuário é escapado no HTML.
 */
public abstract class TemplatedEmailSender implements EmailSender {

    static final String SUBJECT_SUFFIX = " - Dicionário de Palavras Polissêmicas";
    static final String VERIFICATION_SUBJECT = "Confirme seu e-mail" + SUBJECT_SUFFIX;
    static final String CONTRIBUTION_RECEIVED_SUBJECT = "Recebemos sua sugestão" + SUBJECT_SUFFIX;

    /** Envia uma mensagem já montada. Falhas viram exceção; quem chama decide o que fazer. */
    protected abstract void send(String toEmail, String subject, String text, String html);

    @Override
    public void sendVerification(String toEmail, String name, String link) {
        String text = "Olá, " + name + "!\n\n"
                + "Para confirmar seu e-mail, abra este link:\n" + link + "\n\n"
                + "O link vale por 24 horas.\n"
                + "Se você não criou uma conta, ignore este e-mail.";
        String html = "<p>Olá, " + HtmlUtils.htmlEscape(name) + "!</p>"
                + "<p>Para confirmar seu e-mail, clique no link:</p>"
                + "<p><a href=\"" + HtmlUtils.htmlEscape(link) + "\">Confirmar meu e-mail</a></p>"
                + "<p>O link vale por 24 horas.</p>"
                + "<p>Se você não criou uma conta, ignore este e-mail.</p>";
        send(toEmail, VERIFICATION_SUBJECT, text, html);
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
}

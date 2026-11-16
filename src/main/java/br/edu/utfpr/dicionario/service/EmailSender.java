package br.edu.utfpr.dicionario.service;

/** Envio de e-mails. Localmente só registra em log; na AWS será o Amazon SES. */
public interface EmailSender {

    /**
     * @param toEmail destinatário
     * @param name nome do destinatário, para a saudação
     * @param link endereço que a pessoa abre para confirmar o e-mail (válido por 24 horas)
     */
    void sendVerification(String toEmail, String name, String link);
}

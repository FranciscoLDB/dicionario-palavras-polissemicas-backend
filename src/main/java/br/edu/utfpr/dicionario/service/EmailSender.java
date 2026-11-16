package br.edu.utfpr.dicionario.service;

/** Envio de e-mails. Localmente só registra em log; na AWS será o Amazon SES. */
public interface EmailSender {

    /**
     * @param toEmail destinatário
     * @param name nome do destinatário, para a saudação
     * @param link endereço que a pessoa abre para confirmar o e-mail (válido por 24 horas)
     */
    void sendVerification(String toEmail, String name, String link);

    /**
     * Confirma ao colaborador que a sugestão foi recebida e está em análise.
     *
     * @param term palavra sugerida, como é exibida
     * @param senseTitle título do sentido sugerido
     */
    void sendContributionReceived(String toEmail, String name, String term, String senseTitle);
}

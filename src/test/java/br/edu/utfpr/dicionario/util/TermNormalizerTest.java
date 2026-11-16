package br.edu.utfpr.dicionario.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TermNormalizerTest {

    @Test
    void removeAcentosCedilhaEMaiusculas() {
        assertEquals("acao", TermNormalizer.normalize("AÇÃO"));
        assertEquals("pe", TermNormalizer.normalize("Pé"));
    }

    @Test
    void removeEspacosSobrando() {
        assertEquals("pe de moleque", TermNormalizer.normalize("  Pé  de   Moleque "));
    }

    @Test
    void nuloViraVazio() {
        assertEquals("", TermNormalizer.normalize(null));
    }

    @Test
    void wordIdTrocaEspacoPorHifen() {
        assertEquals("pe-de-moleque", TermNormalizer.wordId("Pé de Moleque"));
        assertEquals("banco", TermNormalizer.wordId("Banco"));
    }

    @Test
    void primeiraLetraSoAceitaAaZ() {
        assertEquals("a", TermNormalizer.firstLetter(TermNormalizer.normalize("Árvore")));
        assertEquals("", TermNormalizer.firstLetter("3d"));
        assertEquals("", TermNormalizer.firstLetter(""));
    }
}

package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.dto.MatchType;
import br.edu.utfpr.dicionario.dto.SearchItem;
import br.edu.utfpr.dicionario.service.SearchRanker.Entry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchRankerTest {

    private static Entry entry(String normalized) {
        return new Entry(normalized, normalized, normalized);
    }

    private static final List<Entry> ENTRIES = List.of(
            entry("urbano"), entry("banana"), entry("ban"), entry("banco"), entry("pena"), entry("folha"));

    @Test
    void ordenaIgualDepoisComecaComDepoisContem() {
        List<SearchItem> result = SearchRanker.rank("ban", ENTRIES);

        assertEquals(List.of("ban", "banco", "banana", "urbano"),
                result.stream().map(SearchItem::wordId).toList());
        assertEquals(List.of(MatchType.EXACT, MatchType.PREFIX, MatchType.PREFIX, MatchType.CONTAINS),
                result.stream().map(SearchItem::match).toList());
    }

    @Test
    void encontraTermoComErroDeDigitacao() {
        List<SearchItem> result = SearchRanker.rank("bamco", ENTRIES);

        assertEquals("banco", result.get(0).wordId());
        assertEquals(MatchType.SIMILAR, result.get(0).match());
    }

    @Test
    void palavraCurtaAceitaUmaLetraTrocada() {
        List<SearchItem> result = SearchRanker.rank("pema", ENTRIES);

        assertEquals(List.of("pena"), result.stream().map(SearchItem::wordId).toList());
    }

    @Test
    void textoSemRelacaoNaoRetornaNada() {
        assertTrue(SearchRanker.rank("xyzw", ENTRIES).isEmpty());
    }

    @Test
    void limitaADezResultados() {
        List<Entry> muitos = IntStream.range(0, 30).mapToObj(i -> entry("casa" + i)).toList();

        assertEquals(10, SearchRanker.rank("casa", muitos).size());
    }
}

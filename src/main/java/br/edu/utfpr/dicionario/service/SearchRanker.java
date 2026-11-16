package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.dto.MatchType;
import br.edu.utfpr.dicionario.dto.SearchItem;
import org.apache.commons.text.similarity.JaroWinklerSimilarity;
import org.apache.commons.text.similarity.LevenshteinDistance;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Regra de relevância da busca: igual > começa com > contém > parecido.
 * Sem estado e sem acesso a banco, para poder ser testada isoladamente.
 */
public final class SearchRanker {

    static final int MAX_RESULTS = 10;
    static final double MIN_JARO_WINKLER = 0.85;

    private static final JaroWinklerSimilarity JARO_WINKLER = new JaroWinklerSimilarity();
    // O limite 2 faz o cálculo parar cedo quando a distância passa disso (devolve -1).
    private static final LevenshteinDistance LEVENSHTEIN = new LevenshteinDistance(2);

    private SearchRanker() {
    }

    /** Termo do índice em memória. */
    public record Entry(String wordId, String term, String normalizedTerm) {
    }

    private record Scored(Entry entry, MatchType match, double similarity) {
    }

    /** @param query texto já normalizado */
    public static List<SearchItem> rank(String query, List<Entry> entries) {
        return entries.stream()
                .map(entry -> score(query, entry))
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(Scored::match)
                        .thenComparing(Comparator.comparingDouble(Scored::similarity).reversed())
                        .thenComparing(s -> s.entry().normalizedTerm()))
                .limit(MAX_RESULTS)
                .map(s -> new SearchItem(s.entry().wordId(), s.entry().term(), s.match()))
                .toList();
    }

    private static Scored score(String query, Entry entry) {
        String term = entry.normalizedTerm();
        double similarity = JARO_WINKLER.apply(query, term);

        MatchType match;
        if (term.equals(query)) {
            match = MatchType.EXACT;
        } else if (term.startsWith(query)) {
            match = MatchType.PREFIX;
        } else if (term.contains(query)) {
            match = MatchType.CONTAINS;
        } else if (similarity >= MIN_JARO_WINKLER || withinEditDistance(query, term)) {
            match = MatchType.SIMILAR;
        } else {
            return null;
        }
        return new Scored(entry, match, similarity);
    }

    /** Até 1 troca para termos de até 5 letras, até 2 para os maiores. */
    private static boolean withinEditDistance(String query, String term) {
        int allowed = term.length() <= 5 ? 1 : 2;
        int distance = LEVENSHTEIN.apply(query, term);
        return distance >= 0 && distance <= allowed;
    }
}

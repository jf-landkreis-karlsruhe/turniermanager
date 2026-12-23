package de.jf.karlsruhe.model.dto;

import java.util.List;

/** Tabelle einer Liga für den Live-Ticker, Einträge in Reihenfolge der Platzierung. */
public record ExportTableDTO(String league, List<Row> rows) {

    public record Row(
            int rank,
            String team,
            int games,
            int victories,
            int draws,
            int defeats,
            int goalsFor,
            int goalsAgainst,
            int points
    ) {}
}

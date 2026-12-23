package de.jf.karlsruhe.export;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** Holt die Exportdaten einer weiteren Turniermanager-Instanz. */
@Component
public class PeerClient {

    /** @param ageGroups Verweis aus dem Altersgruppen-Verzeichnis auf die Daten der Gruppe */
    public record PeerData(Map<JsonNode, JsonNode> ageGroups) {
    }

    private final RestClient client;

    public PeerClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(10));
        client = RestClient.builder().requestFactory(factory).build();
    }

    public PeerData fetch(String baseUrl) {
        Map<JsonNode, JsonNode> ageGroups = new LinkedHashMap<>();
        JsonNode tournament;
        try {
            tournament = client.get().uri(baseUrl + "/export/tournament").retrieve().body(JsonNode.class);
        } catch (HttpClientErrorException.NotFound e) {
            return new PeerData(ageGroups); // dort ist noch kein Turnier angelegt
        }
        for (JsonNode reference : tournament.path("ageGroups")) {
            ageGroups.put(reference, client.get()
                    .uri(baseUrl + "/export/agegroup/{id}", reference.path("id").asText())
                    .retrieve().body(JsonNode.class));
        }
        return new PeerData(ageGroups);
    }
}

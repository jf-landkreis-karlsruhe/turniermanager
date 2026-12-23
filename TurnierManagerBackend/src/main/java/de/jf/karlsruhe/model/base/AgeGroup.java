package de.jf.karlsruhe.model.base;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import lombok.*;
import org.hibernate.annotations.GenericGenerator;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AgeGroup {

    @Id
    @GeneratedValue(generator = "UUID")
    @GenericGenerator(
            name = "UUID",
            strategy = "org.hibernate.id.UUIDGenerator"
    )
    private UUID id;
    private String name;

    /**
     * Eigene Startzeit der Altersgruppe, falls sie später als das Turnier beginnt. Gilt auch für die
     * Hauptrunde, wenn die Gruppe bis dahin noch nicht angefangen hat.
     */
    private LocalDateTime startTime;


}
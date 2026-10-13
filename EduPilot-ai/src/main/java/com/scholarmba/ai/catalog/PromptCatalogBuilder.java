package com.scholarmba.ai.catalog;

import org.springframework.stereotype.Component;
import java.util.stream.Collectors;

@Component
public class PromptCatalogBuilder {

    public String buildContext(BusinessCatalog catalog) {
        StringBuilder sb = new StringBuilder();
        sb.append("# CATALOGUE MÉTIER (CONTEXTE)\n\n");
        sb.append("Tu es un analyste de données scolaires. Utilise UNIQUEMENT les entités et attributs métier listés.\n\n");

        for (BusinessEntity entity : catalog.getEntities()) {
            sb.append("## Entité : ").append(entity.getName()).append("\n");
            sb.append("Description : ").append(entity.getDescription()).append("\n");
            if (entity.getSynonyms() != null && !entity.getSynonyms().isEmpty()) {
                sb.append("Synonymes : ").append(String.join(", ", entity.getSynonyms())).append("\n");
            }
            sb.append("Attributs :\n");
            for (BusinessAttribute attr : entity.getAttributes()) {
                sb.append("- ").append(attr.getName()).append(" (type: ").append(attr.getType()).append(")\n");
            }
            sb.append("\n");
        }

        sb.append("# RELATIONS\n");
        for (BusinessRelation rel : catalog.getRelations()) {
            sb.append("- ").append(rel.getFrom()).append(" vers ").append(rel.getTo()).append(" (").append(rel.getType()).append(")\n");
        }

        return sb.toString();
    }
}

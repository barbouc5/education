package com.scholarmba.ai.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
@RequiredArgsConstructor
public class BusinessToSqlTranslator {

    private final BusinessCatalogService catalogService;
    private final ObjectMapper objectMapper;

    public String translate(String businessJson) throws Exception {
        JsonNode root = objectMapper.readTree(businessJson);
        String entityName = root.get("entity").asText();

        BusinessEntity entity = catalogService.getEntity(entityName)
                .orElseThrow(() -> new IllegalArgumentException("Entité inconnue : " + entityName));

        // 1. SELECT (On récupère tous les attributs si aucun champ n'est spécifié pour avoir un contexte complet)
        List<String> selectParts = new ArrayList<>();
        if (root.has("fields") && root.get("fields").size() > 0) {
            for (JsonNode field : root.get("fields")) {
                String fieldName = field.asText();
                entity.getAttributes().stream()
                        .filter(a -> a.getName().equalsIgnoreCase(fieldName))
                        .findFirst()
                        .ifPresent(a -> selectParts.add(a.getColumn() + " AS " + a.getName()));
            }
        } else {
            // Par défaut, on prend tous les attributs définis
            for (BusinessAttribute attr : entity.getAttributes()) {
                selectParts.add(attr.getColumn() + " AS " + attr.getName());
            }
        }

        String select = "SELECT " + String.join(", ", selectParts);

        // 2. FROM
        String from = " FROM " + entity.getTable();

        // 3. WHERE
        StringBuilder where = new StringBuilder();
        if (root.has("filters") && root.get("filters").isArray()) {
            where.append(" WHERE ");
            List<String> filterClauses = new ArrayList<>();
            for (JsonNode filter : root.get("filters")) {
                String fieldName = filter.get("field").asText();
                String operator = filter.get("operator").asText();
                String value = filter.get("value").asText();

                entity.getAttributes().stream()
                        .filter(a -> a.getName().equalsIgnoreCase(fieldName))
                        .findFirst()
                        .ifPresent(a -> {
                            String valueFormatted = value;
                            if (!isNumeric(value)) {
                                valueFormatted = "'" + value + "'";
                            }
                            filterClauses.add(a.getColumn() + " " + operator + " " + valueFormatted);
                        });
            }
            where.append(String.join(" AND ", filterClauses));
        }

        return select + from + (where.length() > 7 ? where.toString() : "") + " LIMIT 500";
    }

    private boolean isNumeric(String str) {
        if (str == null) return false;
        return str.matches("-?\\d+(\\.\\d+)?");
    }
}

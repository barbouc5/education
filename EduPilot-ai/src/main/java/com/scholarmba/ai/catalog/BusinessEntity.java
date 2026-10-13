package com.scholarmba.ai.catalog;

import lombok.Data;
import java.util.List;

@Data
public class BusinessEntity {
    private String name;
    private String description;
    private String table;
    private List<String> synonyms;
    private List<BusinessAttribute> attributes;
}

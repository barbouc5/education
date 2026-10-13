package com.scholarmba.ai.catalog;

import lombok.Data;
import java.util.List;

@Data
public class BusinessCatalog {
    private String version;
    private String domain;
    private List<BusinessEntity> entities;
    private List<BusinessRelation> relations;
}

package com.scholarmba.dto;

import lombok.Data;

@Data
public class CoursDTO {
    private Long id;
    private String code;
    private String nom;
    private Integer coefficient;
}

package com.scholarmba.ai.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class PromptRequestDTO {
    @NotBlank(message = "Le prompt ne peut pas être vide")
    private String prompt;
}

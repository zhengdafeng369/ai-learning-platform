package com.ai.learning.modules.auth.dto;

import lombok.Data;

@Data
public class LoginDTO {

    private String phone;

    private String password;

    private java.util.UUID applicationReceipt;

    @com.fasterxml.jackson.annotation.JsonIgnore
    private Long expectedUserId;
}
package com.blinkut.contracts.api;

import java.util.List;

public record EvalSetupResponse(List<EvalUser> users) {

    public record EvalUser(String id, String token) {
    }
}

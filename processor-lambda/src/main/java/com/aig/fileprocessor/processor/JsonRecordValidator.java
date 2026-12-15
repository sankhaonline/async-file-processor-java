package com.aig.fileprocessor.processor;

import com.fasterxml.jackson.databind.JsonNode;

final class JsonRecordValidator {

    private JsonRecordValidator() {
    }

    static boolean isValid(JsonNode node) {
        return node != null
                && node.isObject()
                && node.has("id")
                && node.get("id").isNumber()
                && node.has("name")
                && node.get("name").isTextual();
    }
}

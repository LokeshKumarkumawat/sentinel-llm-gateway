package com.bytebyteboot.sentinel.privacy;

import java.util.Set;
import java.util.function.UnaryOperator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Changes every text inside a JSON tree. */
final class JsonText {

    private JsonText() {}

    static void change(JsonNode node, Set<String> skipFields, UnaryOperator<String> change) {
        if (node instanceof ObjectNode object) {
            for (String field : object.propertyNames().toArray(String[]::new)) {
                if (skipFields.contains(field)) continue;
                JsonNode value = object.get(field);
                if (value.isString()) {
                    object.put(field, change.apply(value.stringValue()));
                } else {
                    change(value, skipFields, change);
                }
            }
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                JsonNode value = array.get(i);
                if (value.isString()) {
                    array.set(i, change.apply(value.stringValue()));
                } else {
                    change(value, skipFields, change);
                }
            }
        }
    }
}

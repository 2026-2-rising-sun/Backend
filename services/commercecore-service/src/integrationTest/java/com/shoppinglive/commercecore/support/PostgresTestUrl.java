package com.shoppinglive.commercecore.support;

public final class PostgresTestUrl {
    private PostgresTestUrl() {}

    public static String withSchema(String url, String schema) {
        if (url.contains("?")) {
            return url + "&currentSchema=" + schema;
        }
        return url + "?currentSchema=" + schema;
    }
}

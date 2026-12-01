package com.chickennw.utils.database.audit;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

public record AuditRecord(long id, long createdAt, String server, UUID playerUuid, String playerName, UUID targetUuid,
                          String targetName, String subject, Double amount, String world, Double x, Double y, Double z,
                          JsonObject details) {

    static AuditRecord of(ResultSet resultSet) throws SQLException {
        return new AuditRecord(resultSet.getLong("id"), resultSet.getLong("created_at"), resultSet.getString("server"),
                uuid(resultSet.getString("player_uuid")), resultSet.getString("player_name"),
                uuid(resultSet.getString("target_uuid")), resultSet.getString("target_name"), resultSet.getString("subject"),
                number(resultSet, "amount"), resultSet.getString("world"), number(resultSet, "x"), number(resultSet, "y"),
                number(resultSet, "z"), details(resultSet.getString("details")));
    }

    private static UUID uuid(String value) {
        return value == null ? null : UUID.fromString(value);
    }

    private static Double number(ResultSet resultSet, String column) throws SQLException {
        double value = resultSet.getDouble(column);
        return resultSet.wasNull() ? null : value;
    }

    private static JsonObject details(String value) {
        return value == null ? new JsonObject() : JsonParser.parseString(value).getAsJsonObject();
    }
}

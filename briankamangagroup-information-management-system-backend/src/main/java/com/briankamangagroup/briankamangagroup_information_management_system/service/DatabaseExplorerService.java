package com.briankamangagroup.briankamangagroup_information_management_system.service;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.briankamangagroup.briankamangagroup_information_management_system.dto.DatabaseColumnDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.DatabasePageDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.DatabaseTableDto;
import com.briankamangagroup.briankamangagroup_information_management_system.entity.AppImportedTable;
import com.briankamangagroup.briankamangagroup_information_management_system.repository.AppImportedTableRepository;

@Service
public class DatabaseExplorerService {
    private static final int DEFAULT_PAGE_SIZE = 100;
    private static final int MAX_PAGE_SIZE = 250;

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;
    private final AppImportedTableRepository importedTableRepository;
    private final Set<String> allowedTables;
    private final boolean allowAllTables;

    @Autowired
    public DatabaseExplorerService(
            DataSource dataSource,
            JdbcTemplate jdbcTemplate,
            @Value("${app.crud.allowed-tables:}") String configuredTables,
            AppImportedTableRepository importedTableRepository) {
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
        this.importedTableRepository = importedTableRepository;
        this.allowedTables = Arrays.stream(configuredTables.split(","))
                .map(String::trim)
                .filter(name -> !name.isEmpty() && !name.equals("*"))
                .map(name -> name.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        this.allowAllTables = Arrays.stream(configuredTables.split(","))
                .map(String::trim)
                .anyMatch("*"::equals);
    }

    public DatabaseExplorerService(
            DataSource dataSource,
            JdbcTemplate jdbcTemplate,
            String configuredTables) {
        this(dataSource, jdbcTemplate, configuredTables, null);
    }

    public void checkConnection() {
        try (Connection connection = dataSource.getConnection()) {
            if (!connection.isValid(5)) {
                throw new SQLException("The configured database connection is not valid");
            }
        } catch (SQLException exception) {
            throw databaseError("Could not verify the configured database connection", exception);
        }
    }

    public List<DatabaseTableDto> listTables() {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            String currentCatalog = connection.getCatalog();
            Set<String> importedTables = importedTableIds(currentCatalog);
            List<TableRef> tables = new ArrayList<>();
            try (ResultSet result = metadata.getTables(currentCatalog, null, "%", new String[]{"TABLE"})) {
                while (result.next()) {
                    String schema = result.getString("TABLE_SCHEM");
                    String name = result.getString("TABLE_NAME");
                    String id = tableId(schema, name);
                    if (isAllowed(id, qualifiedTableId(currentCatalog, schema, name), importedTables)) {
                        tables.add(new TableRef(schema, name, id, null));
                    }
                }
            }

            if (importedTableRepository != null) {
                for (AppImportedTable imported : importedTableRepository.findAll()) {
                    String catalog = imported.getDatabaseName();
                    if (catalog == null || catalog.equalsIgnoreCase(currentCatalog)) continue;
                    String schema = imported.getSchemaName();
                    String name = imported.getTableName();
                    if (!catalog.equalsIgnoreCase(connection.getCatalog())) connection.setCatalog(catalog);
                    if (tableExists(metadata, connection.getCatalog(), schema, name)) {
                        tables.add(new TableRef(
                                schema,
                                name,
                                qualifiedTableId(catalog, schema, name),
                                catalog));
                    }
                }
            }
            tables.sort(Comparator.comparing(TableRef::id, String.CASE_INSENSITIVE_ORDER));
            List<DatabaseTableDto> visibleTables = new ArrayList<>();
            for (TableRef table : tables) {
                String catalog = table.catalog() == null ? currentCatalog : table.catalog();
                if (!catalog.equalsIgnoreCase(connection.getCatalog())) connection.setCatalog(catalog);
                visibleTables.add(describeTable(metadata, catalog, table));
            }
            return visibleTables;
        } catch (SQLException exception) {
            throw databaseError("Could not read database table metadata", exception);
        }
    }

    public DatabasePageDto listRecords(String tableId, int page, int requestedSize) {
        if (page < 0) {
            throw badRequest("Page must be zero or greater");
        }
        int size = requestedSize <= 0 ? DEFAULT_PAGE_SIZE : Math.min(requestedSize, MAX_PAGE_SIZE);
        TableRef table = requireTable(tableId);
        DatabaseTableDto definition = describe(table);
        List<String> orderBy = definition.primaryKeys().isEmpty()
                ? List.of()
                : definition.primaryKeys();
        String ordering = orderBy.isEmpty()
                ? "ORDER BY (SELECT NULL)"
                : "ORDER BY " + orderBy.stream().map(this::quote).collect(Collectors.joining(", "));

        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
            String paging = product.contains("microsoft sql server")
                    ? ordering + " OFFSET ? ROWS FETCH NEXT ? ROWS ONLY"
                    : ordering + " LIMIT ? OFFSET ?";
            String sql = "SELECT * FROM " + quote(table) + " " + paging;
            List<Object> parameters = product.contains("microsoft sql server")
                    ? List.of(Math.multiplyExact(page, size), size)
                    : List.of(size, Math.multiplyExact(page, size));
            List<Map<String, Object>> records = jdbcTemplate.queryForList(sql, parameters.toArray());
            Long total = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM " + quote(table), Long.class);
            return new DatabasePageDto(records, page, size, total == null ? 0 : total);
        } catch (SQLException exception) {
            throw databaseError("Could not read database records", exception);
        } catch (ArithmeticException exception) {
            throw badRequest("Requested page is too large");
        }
    }

    public void createRecord(String tableId, Map<String, Object> values, String currentUser) {
        TableRef table = requireWritableTable(tableId);
        DatabaseTableDto definition = describe(table);
        Map<String, Integer> columnTypes = columnTypes(table);
        Map<ColumnRef, Object> insertValues = valuesFor(definition, values, true, columnTypes);
        addAuditValue(insertValues, definition, columnTypes, "created_by", currentUser);
        addAuditValue(insertValues, definition, columnTypes, "created_date", Timestamp.valueOf(LocalDateTime.now()));
        definition.columns().stream()
                .filter(column -> column.name().equalsIgnoreCase("is_active")
                        && column.type().equalsIgnoreCase("bit")
                        && !column.nullable()
                        && !column.hasDefault()
                        && !column.generated())
                .findFirst()
                .ifPresent(column -> insertValues.put(
                        findColumn(definition, column.name(), columnTypes), true));

        String sql;
        Object[] parameters;
        if (insertValues.isEmpty()) {
            sql = "INSERT INTO " + quote(table) + " DEFAULT VALUES";
            parameters = new Object[0];
        } else {
            String columns = insertValues.keySet().stream()
                    .map(column -> quote(column.name()))
                    .collect(Collectors.joining(", "));
            String placeholders = insertValues.keySet().stream()
                    .map(ignored -> "?")
                    .collect(Collectors.joining(", "));
            sql = "INSERT INTO " + quote(table) + " (" + columns + ") VALUES (" + placeholders + ")";
            parameters = insertValues.entrySet().stream()
                    .map(entry -> convert(entry.getValue(), entry.getKey().jdbcType()))
                    .toArray();
        }
        jdbcTemplate.update(sql, parameters);
    }

    public void updateRecord(
            String tableId,
            Map<String, Object> key,
            Map<String, Object> values,
            String currentUser) {
        TableRef table = requireWritableTable(tableId);
        DatabaseTableDto definition = describe(table);
        Map<String, Integer> columnTypes = columnTypes(table);
        Map<ColumnRef, Object> keys = primaryKeyValues(definition, key, columnTypes);
        Map<ColumnRef, Object> updates = valuesFor(definition, values, false, columnTypes);
        addAuditValue(updates, definition, columnTypes, "modified_by", currentUser);
        addAuditValue(updates, definition, columnTypes, "modified_date", Timestamp.valueOf(LocalDateTime.now()));
        if (updates.isEmpty()) {
            throw badRequest("Provide at least one editable field");
        }

        String assignments = updates.keySet().stream()
                .map(column -> quote(column.name()) + " = ?")
                .collect(Collectors.joining(", "));
        String where = keys.keySet().stream()
                .map(column -> quote(column.name()) + " = ?")
                .collect(Collectors.joining(" AND "));
        List<Object> parameters = new ArrayList<>();
        updates.forEach((column, value) -> parameters.add(convert(value, column.jdbcType())));
        keys.forEach((column, value) -> parameters.add(convert(value, column.jdbcType())));

        int changed = jdbcTemplate.update(
                "UPDATE " + quote(table) + " SET " + assignments + " WHERE " + where,
                parameters.toArray());
        if (changed == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found");
        }
    }

    public void deleteRecord(String tableId, Map<String, Object> key) {
        TableRef table = requireWritableTable(tableId);
        DatabaseTableDto definition = describe(table);
        Map<ColumnRef, Object> keys = primaryKeyValues(definition, key, columnTypes(table));
        String where = keys.keySet().stream()
                .map(column -> quote(column.name()) + " = ?")
                .collect(Collectors.joining(" AND "));
        Object[] parameters = keys.entrySet().stream()
                .map(entry -> convert(entry.getValue(), entry.getKey().jdbcType()))
                .toArray();
        int deleted = jdbcTemplate.update(
                "DELETE FROM " + quote(table) + " WHERE " + where,
                parameters);
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found");
        }
    }

    public void setRecordActive(
            String tableId,
            Map<String, Object> key,
            boolean active,
            String currentUser) {
        TableRef table = requireWritableTable(tableId);
        DatabaseTableDto definition = describe(table);
        if (!definition.activationSupported()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This table must have an is_active BIT column and deactivated_by/deactivated_date fields to support activation actions");
        }
        Map<String, Integer> columnTypes = columnTypes(table);
        Map<ColumnRef, Object> keys = primaryKeyValues(definition, key, columnTypes);
        ColumnRef activeColumn = findColumn(definition, "is_active", columnTypes);
        Map<ColumnRef, Object> auditValues = new LinkedHashMap<>();
        Timestamp changedAt = Timestamp.valueOf(LocalDateTime.now());
        addAuditValue(auditValues, definition, columnTypes, "modified_by", currentUser);
        addAuditValue(auditValues, definition, columnTypes, "modified_date", changedAt);
        addAuditValue(auditValues, definition, columnTypes, "deactivated_by", active ? null : currentUser);
        addAuditValue(auditValues, definition, columnTypes, "deactivated_date", active ? null : changedAt);

        String assignments = quote(activeColumn.name()) + " = ?"
                + auditValues.keySet().stream()
                .map(column -> ", " + quote(column.name()) + " = ?")
                .collect(Collectors.joining());
        String where = keys.keySet().stream()
                .map(column -> quote(column.name()) + " = ?")
                .collect(Collectors.joining(" AND "));
        List<Object> parameters = new ArrayList<>();
        parameters.add(active);
        auditValues.forEach((column, value) -> parameters.add(convert(value, column.jdbcType())));
        keys.forEach((column, value) -> parameters.add(convert(value, column.jdbcType())));

        int changed = jdbcTemplate.update(
                "UPDATE " + quote(table) + " SET " + assignments + " WHERE " + where,
                parameters.toArray());
        if (changed == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found");
        }
    }

    private DatabaseTableDto describe(TableRef table) {
        try (Connection connection = dataSource.getConnection()) {
            if (table.catalog() != null && !table.catalog().equalsIgnoreCase(connection.getCatalog())) {
                connection.setCatalog(table.catalog());
            }
            String catalog = connection.getCatalog();
            return describeTable(connection.getMetaData(), catalog, table);
        } catch (SQLException exception) {
            throw databaseError("Could not read table metadata", exception);
        }
    }

    private DatabaseTableDto describeTable(
            DatabaseMetaData metadata,
            String catalog,
            TableRef table) throws SQLException {
        Map<String, Integer> primaryKeyOrder = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try (ResultSet result = metadata.getPrimaryKeys(catalog, table.schema(), table.name())) {
            while (result.next()) {
                primaryKeyOrder.put(result.getString("COLUMN_NAME"), result.getInt("KEY_SEQ"));
            }
        }
        List<String> primaryKeys = primaryKeyOrder.entrySet().stream()
                .sorted(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .toList();

        List<OrderedColumn> columns = new ArrayList<>();
        try (ResultSet result = metadata.getColumns(catalog, table.schema(), table.name(), "%")) {
            while (result.next()) {
                String name = result.getString("COLUMN_NAME");
                String typeName = result.getString("TYPE_NAME");
                boolean generated = "YES".equalsIgnoreCase(result.getString("IS_AUTOINCREMENT"))
                        || "YES".equalsIgnoreCase(result.getString("IS_GENERATEDCOLUMN"))
                        || "timestamp".equalsIgnoreCase(typeName)
                        || "rowversion".equalsIgnoreCase(typeName);
                columns.add(new OrderedColumn(
                        result.getInt("ORDINAL_POSITION"),
                        new ColumnRef(
                                name,
                                result.getInt("DATA_TYPE"),
                                typeName,
                                result.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls,
                                generated,
                                primaryKeyOrder.containsKey(name),
                                result.getString("COLUMN_DEF") != null)));
            }
        }
        List<DatabaseColumnDto> columnDtos = columns.stream()
                .sorted(Comparator.comparingInt(OrderedColumn::ordinalPosition))
                .map(OrderedColumn::column)
                .map(column -> new DatabaseColumnDto(
                    column.name(),
                    column.typeName(),
                    column.nullable(),
                    column.generated(),
                    column.primaryKey(),
                    column.hasDefault()))
                .toList();
        boolean hasActiveFlag = columns.stream()
                .map(OrderedColumn::column)
                .anyMatch(column -> column.name().equalsIgnoreCase("is_active")
                        && (column.jdbcType() == Types.BIT || column.jdbcType() == Types.BOOLEAN));
        Map<String, ColumnRef> columnsByName = columns.stream()
                .map(OrderedColumn::column)
                .collect(Collectors.toMap(
                        column -> column.name().toLowerCase(Locale.ROOT),
                        column -> column));
        boolean hasDeactivationAudit = Set.of("deactivated_by", "deactivated_date").stream()
                .map(columnsByName::get)
                .allMatch(column -> column != null && column.nullable() && !column.generated());
        return new DatabaseTableDto(
                table.id(),
                table.schema(),
                table.name(),
                !primaryKeys.isEmpty(),
                !primaryKeys.isEmpty() && hasActiveFlag && hasDeactivationAudit,
                primaryKeys,
                columnDtos);
    }

    private TableRef requireTable(String id) {
        return listTableRefs().stream()
                .filter(table -> table.id().equalsIgnoreCase(id))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Table is not enabled"));
    }

    private List<TableRef> listTableRefs() {
        try (Connection connection = dataSource.getConnection()) {
            String currentCatalog = connection.getCatalog();
            Set<String> importedTables = importedTableIds(currentCatalog);
            List<TableRef> tables = new ArrayList<>();
            try (ResultSet result = connection.getMetaData().getTables(
                    currentCatalog, null, "%", new String[]{"TABLE"})) {
                while (result.next()) {
                    String schema = result.getString("TABLE_SCHEM");
                    String name = result.getString("TABLE_NAME");
                    String id = tableId(schema, name);
                    if (isAllowed(id, qualifiedTableId(currentCatalog, schema, name), importedTables)) {
                        tables.add(new TableRef(schema, name, id, null));
                    }
                }
            }
            if (importedTableRepository != null) {
                for (AppImportedTable imported : importedTableRepository.findAll()) {
                    String catalog = imported.getDatabaseName();
                    if (catalog == null || catalog.equalsIgnoreCase(currentCatalog)) continue;
                    String schema = imported.getSchemaName();
                    String name = imported.getTableName();
                    if (!catalog.equalsIgnoreCase(connection.getCatalog())) connection.setCatalog(catalog);
                    if (tableExists(connection.getMetaData(), connection.getCatalog(), schema, name)) {
                        tables.add(new TableRef(
                                schema,
                                name,
                                qualifiedTableId(catalog, schema, name),
                                catalog));
                    }
                }
            }
            return tables;
        } catch (SQLException exception) {
            throw databaseError("Could not read database table metadata", exception);
        }
    }

    private TableRef requireWritableTable(String id) {
        TableRef table = requireTable(id);
        if (!describe(table).writable()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Table has no primary key and is read-only");
        }
        return table;
    }

    private Map<ColumnRef, Object> valuesFor(
            DatabaseTableDto definition,
            Map<String, Object> values,
            boolean insert,
            Map<String, Integer> columnTypes) {
        if (values == null) {
            throw badRequest("Record values are required");
        }
        Map<ColumnRef, Object> permitted = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            DatabaseColumnDto column = definition.columns().stream()
                    .filter(candidate -> candidate.name().equalsIgnoreCase(entry.getKey()))
                    .findFirst()
                    .orElseThrow(() -> badRequest("Unknown field: " + entry.getKey()));
            if (column.generated() || (!insert && column.primaryKey()) || isManagedColumn(column.name())) {
                throw badRequest("Field cannot be changed: " + column.name());
            }
            if (entry.getValue() == null && !column.nullable()) {
                throw badRequest("Field cannot be null: " + column.name());
            }
            ColumnRef ref = findColumn(definition, column.name(), columnTypes);
            permitted.put(ref, entry.getValue());
        }
        return permitted;
    }

    private void addAuditValue(
            Map<ColumnRef, Object> values,
            DatabaseTableDto definition,
            Map<String, Integer> columnTypes,
            String name,
            Object value) {
        definition.columns().stream()
                .filter(column -> column.name().equalsIgnoreCase(name) && !column.generated())
                .findFirst()
                .ifPresent(column -> values.put(findColumn(definition, column.name(), columnTypes), value));
    }

    private boolean isManagedColumn(String name) {
        return Set.of(
                "created_by", "created_date", "modified_by", "modified_date",
                "deactivated_by", "deactivated_date", "is_active")
                .contains(name.toLowerCase(Locale.ROOT));
    }

    private Map<ColumnRef, Object> primaryKeyValues(
            DatabaseTableDto definition,
            Map<String, Object> suppliedKeys,
            Map<String, Integer> columnTypes) {
        if (suppliedKeys == null || definition.primaryKeys().isEmpty()) {
            throw badRequest("Primary key values are required");
        }
        Map<ColumnRef, Object> keys = new LinkedHashMap<>();
        for (String primaryKey : definition.primaryKeys()) {
            Map.Entry<String, Object> entry = suppliedKeys.entrySet().stream()
                    .filter(candidate -> candidate.getKey().equalsIgnoreCase(primaryKey))
                    .findFirst()
                    .orElseThrow(() -> badRequest("Missing primary key: " + primaryKey));
            if (entry.getValue() == null) {
                throw badRequest("Primary key cannot be null: " + primaryKey);
            }
            keys.put(findColumn(definition, primaryKey, columnTypes), entry.getValue());
        }
        if (keys.size() != suppliedKeys.size()) {
            throw badRequest("Unexpected primary key field");
        }
        return keys;
    }

    private ColumnRef findColumn(
            DatabaseTableDto definition,
            String name,
            Map<String, Integer> columnTypes) {
        return definition.columns().stream()
                .filter(column -> column.name().equalsIgnoreCase(name))
                .map(column -> new ColumnRef(
                        column.name(),
                        columnTypes.get(column.name().toLowerCase(Locale.ROOT)),
                        column.type(),
                        column.nullable(),
                        column.generated(),
                        column.primaryKey(),
                        column.hasDefault()))
                .findFirst()
                .orElseThrow(() -> badRequest("Unknown field: " + name));
    }

    private Map<String, Integer> columnTypes(TableRef table) {
        Map<String, Integer> types = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try (Connection connection = dataSource.getConnection()) {
            if (table.catalog() != null && !table.catalog().equalsIgnoreCase(connection.getCatalog())) {
                connection.setCatalog(table.catalog());
            }
            try (ResultSet result = connection.getMetaData().getColumns(
                    connection.getCatalog(), table.schema(), table.name(), "%")) {
            while (result.next()) {
                types.put(result.getString("COLUMN_NAME"), result.getInt("DATA_TYPE"));
            }
            }
        } catch (SQLException exception) {
            throw databaseError("Could not read column metadata", exception);
        }
        return types;
    }

    private Object convert(Object value, int jdbcType) {
        if (value == null) {
            return null;
        }
        String text = value.toString();
        try {
            return switch (jdbcType) {
                case Types.TINYINT -> Byte.valueOf(text);
                case Types.SMALLINT -> Short.valueOf(text);
                case Types.INTEGER -> Integer.valueOf(text);
                case Types.BIGINT -> Long.valueOf(text);
                case Types.NUMERIC, Types.DECIMAL -> new BigDecimal(text);
                case Types.FLOAT, Types.REAL, Types.DOUBLE -> Double.valueOf(text);
                case Types.BIT, Types.BOOLEAN -> value instanceof Boolean
                        ? value
                        : Boolean.valueOf(text);
                case Types.DATE -> Date.valueOf(LocalDate.parse(text));
                case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB ->
                        Base64.getDecoder().decode(text);
                case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> Timestamp.valueOf(
                        LocalDateTime.parse(text.replace(' ', 'T')));
                default -> value;
            };
        } catch (IllegalArgumentException exception) {
            throw badRequest("Invalid value for database field");
        }
    }

    private Set<String> importedTableIds(String currentCatalog) {
        if (importedTableRepository == null) return Set.of();
        return importedTableRepository.findAll().stream()
                .map(table -> qualifiedTableId(
                        table.getDatabaseName() == null ? currentCatalog : table.getDatabaseName(),
                        table.getSchemaName(),
                        table.getTableName()))
                .map(id -> id.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
    }

    private boolean isAllowed(String id, String qualifiedId, Set<String> importedTables) {
        String normalizedId = id.toLowerCase(Locale.ROOT);
        return allowAllTables
                || allowedTables.contains(normalizedId)
                || allowedTables.contains(qualifiedId.toLowerCase(Locale.ROOT))
                || importedTables.contains(qualifiedId.toLowerCase(Locale.ROOT));
    }

    private boolean tableExists(DatabaseMetaData metadata, String catalog, String schema, String table)
            throws SQLException {
        try (ResultSet result = metadata.getTables(catalog, schema, "%", new String[]{"TABLE"})) {
            while (result.next()) {
                if (table.equalsIgnoreCase(result.getString("TABLE_NAME"))
                        && schema.equalsIgnoreCase(result.getString("TABLE_SCHEM"))) return true;
            }
        }
        return false;
    }

    private static String tableId(String schema, String name) {
        return schema == null || schema.isBlank() ? name : schema + "." + name;
    }

    private static String qualifiedTableId(String catalog, String schema, String name) {
        return catalog == null || catalog.isBlank()
                ? tableId(schema, name)
                : catalog + "." + tableId(schema, name);
    }

    private String quote(TableRef table) {
        String qualified = quote(table.schema()) + "." + quote(table.name());
        return table.catalog() == null ? qualified : quote(table.catalog()) + "." + qualified;
    }

    private String quote(String identifier) {
        return "[" + identifier.replace("]", "]]") + "]";
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException databaseError(String message, SQLException cause) {
        return new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, message, cause);
    }

    private record TableRef(String schema, String name, String id, String catalog) {
    }

    private record OrderedColumn(int ordinalPosition, ColumnRef column) {
    }

    private record ColumnRef(
            String name,
            int jdbcType,
            String typeName,
            boolean nullable,
            boolean generated,
            boolean primaryKey,
            boolean hasDefault) {
    }
}

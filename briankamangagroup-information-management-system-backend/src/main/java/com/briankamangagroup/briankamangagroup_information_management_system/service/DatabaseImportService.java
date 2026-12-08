package com.briankamangagroup.briankamangagroup_information_management_system.service;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.microsoft.sqlserver.jdbc.ISQLServerBulkData;
import com.microsoft.sqlserver.jdbc.SQLServerBulkCopy;
import com.microsoft.sqlserver.jdbc.SQLServerBulkCopyOptions;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.DatabaseImportTargetDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.ImportedTablePreviewDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.SaveImportedTableRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.SavedImportedTableDto;
import com.briankamangagroup.briankamangagroup_information_management_system.entity.AppImportedTable;
import com.briankamangagroup.briankamangagroup_information_management_system.repository.AppImportedTableRepository;

@Service
public class DatabaseImportService {
    private static final Logger LOGGER = LoggerFactory.getLogger(DatabaseImportService.class);
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}");
    private static final int MAX_ROWS = 25_000;
    private static final int MAX_COLUMNS = 512;
    private static final int BULK_COPY_BATCH_SIZE = 1_000;
    private static final String GENERATED_KEY_BASE = "__file_import_id";
    private static final Set<String> SYSTEM_DATABASES = Set.of("master", "model", "msdb", "tempdb");
    private static final List<String> GENERATED_COLUMNS = List.of(
            "excel_file_name",
            "excel_full_path",
            "created_date",
            "created_by",
            "modified_date",
            "modified_by",
            "deactivated_date",
            "deactivated_by",
            "is_active");
    private static final Set<String> GENERATED_COLUMN_NAMES = GENERATED_COLUMNS.stream()
            .map(column -> column.toLowerCase(Locale.ROOT))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());

    private final DataSource dataSource;
    private final AppImportedTableRepository importedTableRepository;
    private final String jdbcUrl;
    private final String username;
    private final String password;
    private volatile boolean importedTableConstraintMigrated;

    private record ImportInput(
            List<String> columns,
            List<List<String>> rows,
            List<String> keyColumns,
            List<Boolean> activeStates,
            String sourceFileName,
            String sourceFilePath) {
    }

    private record KeyTuple(List<String> values) {
    }

    private record DbColumn(String name, int jdbcType, boolean generated) {
    }

    private record DbRecord(Map<String, Object> values) {
    }

    private record SyncAnalysis(
            ImportedTablePreviewDto preview,
            List<KeyTuple> incomingKeys,
            Map<KeyTuple, DbRecord> matches,
            Map<KeyTuple, DbRecord> missingRows,
            Map<String, Integer> columnTypes,
            List<String> outputColumns) {
    }

    @Autowired
    public DatabaseImportService(
            DataSource dataSource,
            AppImportedTableRepository importedTableRepository,
            @Value("${spring.datasource.url}") String jdbcUrl,
            @Value("${spring.datasource.username}") String username,
            @Value("${spring.datasource.password}") String password) {
        this.dataSource = dataSource;
        this.importedTableRepository = importedTableRepository;
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
    }

    public DatabaseImportService(DataSource dataSource, AppImportedTableRepository importedTableRepository) {
        this(dataSource, importedTableRepository, "", "", "");
    }

    public DatabaseImportTargetDto targets() {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            requireSqlServer(metadata);
            String currentDatabase = connection.getCatalog();
            List<DatabaseImportTargetDto.DatabaseTargetDto> databases = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            try (ResultSet catalogs = metadata.getCatalogs()) {
                while (catalogs.next()) {
                    String database = catalogs.getString("TABLE_CAT");
                    if (database == null || SYSTEM_DATABASES.contains(database.toLowerCase(Locale.ROOT))
                            || !seen.add(database.toLowerCase(Locale.ROOT))) continue;
                    databases.add(new DatabaseImportTargetDto.DatabaseTargetDto(
                            database,
                            schemas(metadata, database)));
                }
            }
            if (currentDatabase != null && seen.add(currentDatabase.toLowerCase(Locale.ROOT))) {
                databases.add(new DatabaseImportTargetDto.DatabaseTargetDto(
                        currentDatabase,
                        schemas(metadata, currentDatabase)));
            }
            databases.sort((left, right) -> left.name().compareToIgnoreCase(right.name()));
            return new DatabaseImportTargetDto(currentDatabase, List.copyOf(databases));
        } catch (SQLException exception) {
            throw databaseError("Could not list accessible SQL Server databases", exception);
        }
    }

    public ImportedTablePreviewDto preview(SaveImportedTableRequest request) {
        if (request == null) throw badRequest("Choose a table to save");
        String database = validateDatabase(request.database());
        String schema = validateIdentifier(request.schema(), "Schema");
        String table = validateIdentifier(request.table(), "Table");
        ImportInput input = validateInput(request);
        try {
            validateAccessibleDatabase(database);
            try (Connection connection = DriverManager.getConnection(jdbcUrl, username, password)) {
                connection.setCatalog(database);
                DatabaseMetaData metadata = connection.getMetaData();
                requireSqlServer(metadata);
                if (!tableExists(metadata, connection.getCatalog(), schema, table)) {
                    validateUniqueInputKeys(input, Map.of());
                    return new ImportedTablePreviewDto(
                            input.rows().size(), 0, 0, importColumns(input.columns()), List.of());
                }
                SyncAnalysis analysis = analyzeExistingTable(
                        connection, metadata, connection.getCatalog(), schema, table, input);
                return analysis.preview();
            }
        } catch (SQLException exception) {
            throw databaseError("Could not compare imported rows with " + database + "." + schema + "." + table, exception);
        }
    }

    public SavedImportedTableDto save(SaveImportedTableRequest request, String createdBy) {
        if (request == null) throw badRequest("Choose a table to save");
        String database = validateDatabase(request.database());
        String schema = validateIdentifier(request.schema(), "Schema");
        String table = validateIdentifier(request.table(), "Table");
        ImportInput input = validateInput(request);
        if (createdBy == null || createdBy.length() > 100) {
            throw badRequest("The current username must not exceed 100 characters to be recorded in the audit columns");
        }
        LocalDateTime createdAt = LocalDateTime.now();
        List<String> columns = importColumns(input.columns());
        List<List<Object>> rows = enrichRows(input, columns, createdBy, Timestamp.valueOf(createdAt));
        long startedAt = System.nanoTime();
        LOGGER.info("Local-file import started with {} rows and {} columns", rows.size(), columns.size());

        try {
            LOGGER.info("Local-file import checking configured database access");
            validateAccessibleDatabase(database);
            logImportPhase("database access checked", startedAt);
            LOGGER.info("Local-file import preparing registry constraint");
            migrateImportedTableConstraint();
            logImportPhase("registry constraint prepared", startedAt);
            LOGGER.info("Local-file import opening target connection");
            try (Connection connection = DriverManager.getConnection(jdbcUrl, username, password)) {
                connection.setCatalog(database);
                requireSqlServer(connection.getMetaData());
                connection.setAutoCommit(false);
                logImportPhase("target connection opened", startedAt);
                try {
                    DatabaseMetaData metadata = connection.getMetaData();
                    String catalog = connection.getCatalog();
                    ensureSchema(connection, metadata, catalog, schema);
                    boolean exists = tableExists(metadata, catalog, schema, table);
                    logImportPhase("target schema and table checked", startedAt);
                    List<String> columnsAdded;
                    if (exists) {
                        if (!rows.isEmpty()) {
                            validateExistingTableColumns(metadata, catalog, schema, table, columns);
                        }
                        columnsAdded = addMissingColumns(connection, metadata, catalog, schema, table, columns);
                    } else {
                        createTable(connection, schema, table, generatedKeyName(columns), columns);
                        columnsAdded = List.copyOf(columns);
                    }
                    SyncAnalysis analysis = exists
                            ? analyzeExistingTable(connection, metadata, catalog, schema, table, input)
                            : emptyAnalysis(input, columns);
                    validateConfirmedDeletions(request);
                    List<List<Object>> rowsToInsert = new ArrayList<>();
                    int rowsUpdated = 0;
                    int rowsUnchanged = 0;
                    for (int rowIndex = 0; rowIndex < input.rows().size(); rowIndex++) {
                        KeyTuple key = analysis.incomingKeys().get(rowIndex);
                        DbRecord existing = analysis.matches().get(key);
                        if (existing == null) {
                            rowsToInsert.add(rows.get(rowIndex));
                        } else if (isRowChanged(input, rowIndex, existing, analysis.columnTypes())) {
                            updateExistingRow(
                                    connection,
                                    schema,
                                    table,
                                    input,
                                    rowIndex,
                                    existing,
                                    analysis.columnTypes(),
                                    createdBy,
                                    Timestamp.valueOf(LocalDateTime.now()));
                            rowsUpdated++;
                        } else {
                            rowsUnchanged++;
                        }
                    }
                    insertRows(connection, schema, table, columns, rowsToInsert);
                    logImportPhase("new and changed rows synchronized", startedAt);
                    int rowsDeleted = request.deleteMissing()
                            ? deleteConfirmedMissing(
                                    connection, schema, table, input, request, analysis, analysis.columnTypes())
                            : 0;

                    AppImportedTable registeredTable = new AppImportedTable();
                    if (!importedTableRepository.existsByDatabaseNameIgnoreCaseAndSchemaNameIgnoreCaseAndTableNameIgnoreCase(
                            database, schema, table)) {
                        registeredTable.setDatabaseName(database);
                        registeredTable.setSchemaName(schema);
                        registeredTable.setTableName(table);
                        registeredTable.setCreatedBy(createdBy);
                        LOGGER.info("Local-file import saving registry record");
                        importedTableRepository.save(registeredTable);
                        logImportPhase("registry record saved", startedAt);
                    }

                    connection.commit();
                    logImportPhase("transaction committed", startedAt);
                    return new SavedImportedTableDto(
                            database,
                            schema,
                            table,
                            rowsToInsert.size(),
                            rowsUpdated,
                            rowsUnchanged,
                            rowsDeleted,
                            columnsAdded);
                } catch (SQLException | RuntimeException exception) {
                    connection.rollback();
                    throw exception;
                }
            }
        } catch (SQLException exception) {
            LOGGER.error("Local-file import failed", exception);
            throw databaseError(
                    "Could not import rows into " + database + "." + schema + "." + table,
                    exception);
        }
    }

    private ImportInput validateInput(SaveImportedTableRequest request) {
        if (request == null) throw badRequest("Choose a table to save");
        List<String> suppliedColumns = validateColumns(request.columns());
        List<List<String>> suppliedRows = validateRows(request.rows(), suppliedColumns.size());
        List<Integer> sourceIndexes = new ArrayList<>();
        List<String> sourceColumns = new ArrayList<>();
        for (int index = 0; index < suppliedColumns.size(); index++) {
            String column = suppliedColumns.get(index);
            if (!GENERATED_COLUMN_NAMES.contains(column.toLowerCase(Locale.ROOT))) {
                sourceIndexes.add(index);
                sourceColumns.add(column);
            }
        }
        if (sourceColumns.isEmpty()) throw badRequest("Imported data must contain at least one source column");
        List<List<String>> rows = suppliedRows.stream()
                .map(row -> sourceIndexes.stream().map(row::get).toList())
                .toList();

        if (request.keyColumns() == null || request.keyColumns().isEmpty()
                || request.keyColumns().size() > MAX_COLUMNS) {
            throw badRequest("Select at least one unique key column to match records");
        }
        Set<String> sourceNames = new HashSet<>();
        sourceColumns.forEach(column -> sourceNames.add(column.toLowerCase(Locale.ROOT)));
        Set<String> keys = new HashSet<>();
        List<String> keyColumns = new ArrayList<>();
        for (String suppliedKey : request.keyColumns()) {
            String key = suppliedKey == null ? "" : suppliedKey.trim();
            if (key.isEmpty() || !sourceNames.contains(key.toLowerCase(Locale.ROOT))
                    || !keys.add(key.toLowerCase(Locale.ROOT))) {
                throw badRequest("Match keys must be distinct columns in the imported data");
            }
            keyColumns.add(sourceColumns.stream()
                    .filter(column -> column.equalsIgnoreCase(key))
                    .findFirst()
                    .orElseThrow());
        }
        List<Boolean> activeStates;
        if (request.activeStates() == null) {
            activeStates = Collections.nCopies(rows.size(), Boolean.TRUE);
        } else {
            if (request.activeStates().size() != rows.size()
                    || request.activeStates().stream().anyMatch(Objects::isNull)) {
                throw badRequest("Every imported row must have a valid active state");
            }
            activeStates = List.copyOf(request.activeStates());
        }
        String fileName = sourceFileName(request.sourceFileName(), request.table());
        String filePath = sourceFilePath(request.sourceFilePath());
        ImportInput input = new ImportInput(
                List.copyOf(sourceColumns),
                rows,
                List.copyOf(keyColumns),
                activeStates,
                fileName,
                filePath);
        validateUniqueInputKeys(input, Map.of());
        return input;
    }

    private SyncAnalysis emptyAnalysis(ImportInput input, List<String> columns) {
        List<KeyTuple> incomingKeys = validateUniqueInputKeys(input, Map.of());
        return new SyncAnalysis(
                new ImportedTablePreviewDto(input.rows().size(), 0, 0, columns, List.of()),
                incomingKeys,
                Map.of(),
                Map.of(),
                Map.of(),
                columns);
    }

    private SyncAnalysis analyzeExistingTable(
            Connection connection,
            DatabaseMetaData metadata,
            String catalog,
            String schema,
            String table,
            ImportInput input) throws SQLException {
        List<DbColumn> tableColumns = tableColumns(metadata, catalog, schema, table);
        Map<String, Integer> columnTypes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        tableColumns.forEach(column -> columnTypes.put(column.name(), column.jdbcType()));
        for (String key : input.keyColumns()) {
            DbColumn column = tableColumns.stream()
                    .filter(candidate -> candidate.name().equalsIgnoreCase(key))
                    .findFirst()
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "The target table does not contain selected match key '" + key + "'"));
            if (column.generated()) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "A database-generated column cannot be used as an imported match key: " + key);
            }
        }

        List<String> selectColumns = tableColumns.stream()
                .filter(column -> !column.generated())
                .map(DbColumn::name)
                .toList();
        List<String> outputColumns = new ArrayList<>(selectColumns);
        for (String requested : importColumns(input.columns())) {
            if (outputColumns.stream().noneMatch(column -> column.equalsIgnoreCase(requested))) {
                outputColumns.add(requested);
            }
        }
        List<KeyTuple> incomingKeys = validateUniqueInputKeys(input, columnTypes);
        Map<KeyTuple, DbRecord> matches = readMatchingRows(
                connection, schema, table, selectColumns, input, incomingKeys, columnTypes);
        Map<KeyTuple, DbRecord> scopedRecords = readSourceRecords(
                connection,
                schema,
                table,
                selectColumns,
                input,
                columnTypes);
        Set<KeyTuple> incomingKeySet = new HashSet<>(incomingKeys);
        Map<KeyTuple, DbRecord> missingRows = new java.util.LinkedHashMap<>();
        for (Map.Entry<KeyTuple, DbRecord> entry : scopedRecords.entrySet()) {
            if (!incomingKeySet.contains(entry.getKey())) missingRows.put(entry.getKey(), entry.getValue());
        }

        int rowsToInsert = 0;
        int rowsUnchanged = 0;
        int rowsToUpdate = 0;
        for (int index = 0; index < incomingKeys.size(); index++) {
            DbRecord existing = matches.get(incomingKeys.get(index));
            if (existing == null) rowsToInsert++;
            else if (isRowChanged(input, index, existing, columnTypes)) rowsToUpdate++;
            else rowsUnchanged++;
        }

        List<List<String>> missingRecords = missingRows.values().stream()
                .map(record -> outputColumns.stream()
                        .map(column -> displayValue(record.values().get(column)))
                        .toList())
                .toList();
        return new SyncAnalysis(
                new ImportedTablePreviewDto(
                        rowsToInsert, rowsUnchanged, rowsToUpdate, List.copyOf(outputColumns), missingRecords),
                incomingKeys,
                matches,
                missingRows,
                Collections.unmodifiableMap(columnTypes),
                List.copyOf(outputColumns));
    }

    private List<DbColumn> tableColumns(
            DatabaseMetaData metadata,
            String catalog,
            String schema,
            String table) throws SQLException {
        List<DbColumn> columns = new ArrayList<>();
        try (ResultSet result = metadata.getColumns(catalog, schema, table, "%")) {
            while (result.next()) {
                String typeName = result.getString("TYPE_NAME");
                boolean generated = "YES".equalsIgnoreCase(result.getString("IS_AUTOINCREMENT"))
                        || "YES".equalsIgnoreCase(result.getString("IS_GENERATEDCOLUMN"))
                        || "timestamp".equalsIgnoreCase(typeName)
                        || "rowversion".equalsIgnoreCase(typeName);
                columns.add(new DbColumn(
                        result.getString("COLUMN_NAME"),
                        result.getInt("DATA_TYPE"),
                        generated));
            }
        }
        return columns;
    }

    private Map<KeyTuple, DbRecord> readMatchingRows(
            Connection connection,
            String schema,
            String table,
            List<String> selectColumns,
            ImportInput input,
            List<KeyTuple> incomingKeys,
            Map<String, Integer> columnTypes) throws SQLException {
        Map<KeyTuple, DbRecord> matches = new java.util.LinkedHashMap<>();
        if (incomingKeys.isEmpty()) return matches;
        List<String> columns = selectColumns.stream()
                .filter(name -> input.keyColumns().stream().anyMatch(key -> key.equalsIgnoreCase(name)))
                .toList();
        if (columns.size() != input.keyColumns().size()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "The target table is missing one or more selected match-key columns");
        }
        int keysPerQuery = Math.max(1, 2_000 / input.keyColumns().size());
        for (int offset = 0; offset < input.rows().size(); offset += keysPerQuery) {
            int limit = Math.min(offset + keysPerQuery, input.rows().size());
            List<String> predicates = new ArrayList<>();
            for (int rowIndex = offset; rowIndex < limit; rowIndex++) {
                predicates.add("(" + input.keyColumns().stream()
                        .map(key -> quote(actualColumn(selectColumns, key)) + " = ?")
                        .collect(java.util.stream.Collectors.joining(" AND ")) + ")");
            }
            String sql = "SELECT " + selectColumns.stream().map(this::quote)
                    .collect(java.util.stream.Collectors.joining(", "))
                    + " FROM " + quote(schema) + "." + quote(table)
                    + " WHERE " + String.join(" OR ", predicates);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                int parameter = 1;
                for (int rowIndex = offset; rowIndex < limit; rowIndex++) {
                    for (String key : input.keyColumns()) {
                        statement.setString(parameter++, input.rows().get(rowIndex)
                                .get(findColumnIndex(input.columns(), key)));
                    }
                }
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) {
                        DbRecord record = readRecord(result, selectColumns);
                        KeyTuple key = keyFromRecord(record, input.keyColumns(), columnTypes);
                        if (matches.putIfAbsent(key, record) != null) {
                            throw new ResponseStatusException(
                                    HttpStatus.CONFLICT,
                                    "The target table contains duplicate records for a selected match key");
                        }
                    }
                }
            }
        }
        return matches;
    }

    private Map<KeyTuple, DbRecord> readSourceRecords(
            Connection connection,
            String schema,
            String table,
            List<String> selectColumns,
            ImportInput input,
            Map<String, Integer> columnTypes) throws SQLException {
        Map<KeyTuple, DbRecord> records = new java.util.LinkedHashMap<>();
        if (!columnTypes.containsKey("excel_file_name") || !columnTypes.containsKey("excel_full_path")) {
            return records;
        }
        String pathPredicate = input.sourceFilePath() == null
                ? quote(actualColumn(selectColumns, "excel_full_path")) + " IS NULL"
                : quote(actualColumn(selectColumns, "excel_full_path")) + " = ?";
        String sql = "SELECT " + selectColumns.stream().map(this::quote)
                .collect(java.util.stream.Collectors.joining(", "))
                + " FROM " + quote(schema) + "." + quote(table)
                + " WHERE " + quote(actualColumn(selectColumns, "excel_file_name")) + " = ? AND " + pathPredicate;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, input.sourceFileName());
            if (input.sourceFilePath() != null) statement.setString(2, input.sourceFilePath());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    DbRecord record = readRecord(result, selectColumns);
                    KeyTuple key = keyFromRecord(record, input.keyColumns(), columnTypes);
                    if (records.putIfAbsent(key, record) != null) {
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "The target table contains duplicate records for this source file and match key");
                    }
                }
            }
        }
        return records;
    }

    private DbRecord readRecord(ResultSet result, List<String> columns) throws SQLException {
        Map<String, Object> values = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String column : columns) values.put(column, result.getObject(column));
        return new DbRecord(values);
    }

    private KeyTuple keyFromRecord(
            DbRecord record,
            List<String> keyColumns,
            Map<String, Integer> columnTypes) {
        List<String> values = new ArrayList<>(keyColumns.size());
        for (String column : keyColumns) {
            Object value = record.values().get(column);
            if (value == null) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "A source-file record has a null selected match key: " + column);
            }
            values.add(canonicalKeyValue(value, columnTypes.getOrDefault(column, Types.NVARCHAR)));
        }
        return new KeyTuple(List.copyOf(values));
    }

    private List<KeyTuple> validateUniqueInputKeys(ImportInput input, Map<String, Integer> columnTypes) {
        Set<KeyTuple> keys = new HashSet<>();
        List<KeyTuple> rowKeys = new ArrayList<>(input.rows().size());
        for (List<String> row : input.rows()) {
            List<String> values = new ArrayList<>(input.keyColumns().size());
            for (String column : input.keyColumns()) {
                String value = row.get(findColumnIndex(input.columns(), column));
                if (value == null || value.isBlank()) {
                    throw badRequest("Match-key values cannot be blank (" + column + ")");
                }
                values.add(canonicalKeyValue(value, columnTypes.getOrDefault(column, Types.NVARCHAR)));
            }
            KeyTuple key = new KeyTuple(List.copyOf(values));
            if (!keys.add(key)) {
                throw badRequest("Imported rows contain duplicate values for the selected match columns");
            }
            rowKeys.add(key);
        }
        return rowKeys;
    }

    private boolean isRowChanged(
            ImportInput input,
            int rowIndex,
            DbRecord existing,
            Map<String, Integer> columnTypes) {
        List<String> row = input.rows().get(rowIndex);
        for (int index = 0; index < input.columns().size(); index++) {
            String column = input.columns().get(index);
            Integer type = columnTypes.get(column);
            if (type == null || !valuesEqual(row.get(index), existing.values().get(column), type)) return true;
        }
        Integer activeType = columnTypes.get("is_active");
        if (activeType == null) return !input.activeStates().get(rowIndex);
        return !valuesEqual(input.activeStates().get(rowIndex), existing.values().get("is_active"), activeType);
    }

    private boolean valuesEqual(Object incoming, Object existing, int jdbcType) {
        return Objects.equals(
                canonicalValue(incoming, jdbcType),
                canonicalValue(existing, jdbcType));
    }

    private String canonicalValue(Object value, int jdbcType) {
        if (value == null) return null;
        String text = value.toString();
        try {
            return switch (jdbcType) {
                case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT,
                        Types.NUMERIC, Types.DECIMAL, Types.FLOAT, Types.REAL, Types.DOUBLE ->
                        text.isBlank() ? null : new java.math.BigDecimal(text).stripTrailingZeros().toPlainString();
                case Types.BIT, Types.BOOLEAN ->
                        Set.of("1", "true", "yes", "y").contains(text.trim().toLowerCase(Locale.ROOT))
                                ? "true"
                                : "false";
                case Types.DATE -> text.isBlank() ? null : java.sql.Date.valueOf(text).toLocalDate().toString();
                case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> {
                    String timestamp = text.replace('T', ' ');
                    yield timestamp.isBlank()
                            ? null
                            : Timestamp.valueOf(timestamp).toLocalDateTime().toString();
                }
                default -> text;
            };
        } catch (IllegalArgumentException exception) {
            return text;
        }
    }

    private String canonicalKeyValue(Object value, int jdbcType) {
        String canonical = canonicalValue(value, jdbcType);
        if (canonical == null) return null;
        return switch (jdbcType) {
            case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR,
                    Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR ->
                    canonical.toLowerCase(Locale.ROOT);
            default -> canonical;
        };
    }

    private String actualColumn(List<String> columns, String name) {
        return columns.stream()
                .filter(column -> column.equalsIgnoreCase(name))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "The target table does not contain required column '" + name + "'"));
    }

    private String displayValue(Object value) {
        if (value == null) return "";
        if (value instanceof Boolean active) return active.toString();
        if (value instanceof Timestamp timestamp) return timestamp.toLocalDateTime().toString();
        return value.toString();
    }

    private void updateExistingRow(
            Connection connection,
            String schema,
            String table,
            ImportInput input,
            int rowIndex,
            DbRecord existing,
            Map<String, Integer> columnTypes,
            String currentUser,
            Timestamp changedAt) throws SQLException {
        Map<String, Object> values = new java.util.LinkedHashMap<>();
        List<String> sourceRow = input.rows().get(rowIndex);
        for (int index = 0; index < input.columns().size(); index++) {
            values.put(actualColumn(new ArrayList<>(columnTypes.keySet()), input.columns().get(index)),
                    sourceRow.get(index));
        }
        values.put(actualColumn(new ArrayList<>(columnTypes.keySet()), "excel_file_name"), input.sourceFileName());
        values.put(actualColumn(new ArrayList<>(columnTypes.keySet()), "excel_full_path"), input.sourceFilePath());
        values.put(actualColumn(new ArrayList<>(columnTypes.keySet()), "modified_date"), changedAt);
        values.put(actualColumn(new ArrayList<>(columnTypes.keySet()), "modified_by"), currentUser);

        boolean active = input.activeStates().get(rowIndex);
        String activeColumn = actualColumn(new ArrayList<>(columnTypes.keySet()), "is_active");
        boolean wasActive = asBoolean(existing.values().get(activeColumn), true);
        values.put(activeColumn, active);
        if (active != wasActive) {
            String deactivatedBy = actualColumn(new ArrayList<>(columnTypes.keySet()), "deactivated_by");
            String deactivatedDate = actualColumn(new ArrayList<>(columnTypes.keySet()), "deactivated_date");
            values.put(deactivatedBy, active ? null : currentUser);
            values.put(deactivatedDate, active ? null : changedAt);
        }

        String assignments = values.keySet().stream()
                .map(column -> quote(column) + " = ?")
                .collect(java.util.stream.Collectors.joining(", "));
        String where = input.keyColumns().stream()
                .map(key -> quote(actualColumn(new ArrayList<>(columnTypes.keySet()), key)) + " = ?")
                .collect(java.util.stream.Collectors.joining(" AND "));
        String sql = "UPDATE " + quote(schema) + "." + quote(table)
                + " SET " + assignments + " WHERE " + where;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            int parameter = 1;
            for (Map.Entry<String, Object> entry : values.entrySet()) {
                Integer type = columnTypes.get(entry.getKey());
                setTypedValue(statement, parameter++, entry.getValue(), type == null ? Types.NVARCHAR : type);
            }
            for (String key : input.keyColumns()) {
                String value = sourceRow.get(findColumnIndex(input.columns(), key));
                statement.setString(parameter++, value);
            }
            if (statement.executeUpdate() == 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A matching database row changed during import");
            }
        }
    }

    private int deleteConfirmedMissing(
            Connection connection,
            String schema,
            String table,
            ImportInput input,
            SaveImportedTableRequest request,
            SyncAnalysis analysis,
            Map<String, Integer> columnTypes) throws SQLException {
        if (!request.deleteMissing()) return 0;
        List<List<String>> suppliedKeys = request.confirmedMissingKeys();
        if (suppliedKeys == null) {
            throw badRequest("Confirm the displayed missing records before deleting them");
        }
        Set<KeyTuple> confirmedKeys = new HashSet<>();
        for (List<String> values : suppliedKeys) {
            if (values == null || values.size() != input.keyColumns().size()
                    || values.stream().anyMatch(value -> value == null || value.isBlank())) {
                throw badRequest("Confirmed deletion keys do not match the selected match columns");
            }
            KeyTuple key = new KeyTuple(java.util.stream.IntStream.range(0, values.size())
                    .mapToObj(index -> canonicalKeyValue(
                            values.get(index),
                            columnTypes.getOrDefault(input.keyColumns().get(index), Types.NVARCHAR)))
                    .toList());
            if (!confirmedKeys.add(key)) throw badRequest("Confirmed deletion keys must be unique");
        }
        if (confirmedKeys.isEmpty()) return 0;
        Set<KeyTuple> incomingKeys = new HashSet<>(analysis.incomingKeys());
        List<String> actualColumns = new ArrayList<>(columnTypes.keySet());
        String sourceClause = quote(actualColumn(actualColumns, "excel_file_name")) + " = ? AND "
                + (input.sourceFilePath() == null
                        ? quote(actualColumn(actualColumns, "excel_full_path")) + " IS NULL"
                        : quote(actualColumn(actualColumns, "excel_full_path")) + " = ?");
        int deleted = 0;
        for (KeyTuple key : confirmedKeys) {
            if (incomingKeys.contains(key) || !analysis.missingRows().containsKey(key)) continue;
            String keysClause = input.keyColumns().stream()
                    .map(column -> quote(actualColumn(actualColumns, column)) + " = ?")
                    .collect(java.util.stream.Collectors.joining(" AND "));
            String sql = "DELETE FROM " + quote(schema) + "." + quote(table)
                    + " WHERE " + sourceClause + " AND " + keysClause;
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                int parameter = 1;
                statement.setString(parameter++, input.sourceFileName());
                if (input.sourceFilePath() != null) statement.setString(parameter++, input.sourceFilePath());
                for (String value : key.values()) statement.setString(parameter++, value);
                deleted += statement.executeUpdate();
            }
        }
        return deleted;
    }

    private void validateConfirmedDeletions(SaveImportedTableRequest request) {
        if (request.deleteMissing()) {
            if (request.confirmedMissingKeys() == null) {
                throw badRequest("Confirm the displayed missing records before deleting them");
            }
        } else if (request.confirmedMissingKeys() != null && !request.confirmedMissingKeys().isEmpty()) {
            throw badRequest("Missing database records can only be deleted after explicit confirmation");
        }
    }

    private boolean asBoolean(Object value, boolean defaultValue) {
        if (value == null) return defaultValue;
        String text = value.toString().trim().toLowerCase(Locale.ROOT);
        return Set.of("1", "true", "yes", "y").contains(text);
    }

    private void setTypedValue(PreparedStatement statement, int parameter, Object value, int jdbcType)
            throws SQLException {
        if (value == null) {
            statement.setNull(parameter, jdbcType);
        } else {
            statement.setObject(parameter, value);
        }
    }

    private void logImportPhase(String phase, long startedAt) {
        long elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000;
        LOGGER.info("Local-file import phase '{}' completed after {} ms", phase, elapsedMillis);
    }

    private List<String> schemas(DatabaseMetaData metadata, String database) throws SQLException {
        List<String> names = new ArrayList<>();
        try (ResultSet result = metadata.getSchemas(database, "%")) {
            while (result.next()) {
                String schema = result.getString("TABLE_SCHEM");
                if (schema != null) names.add(schema);
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return List.copyOf(names);
    }

    private void validateAccessibleDatabase(String database) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            requireSqlServer(metadata);
            try (ResultSet catalogs = metadata.getCatalogs()) {
                while (catalogs.next()) {
                    if (database.equalsIgnoreCase(catalogs.getString("TABLE_CAT"))) return;
                }
            }
            if (database.equalsIgnoreCase(connection.getCatalog())) return;
        }
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Choose a database accessible through the configured SQL Server connection");
    }

    private void ensureSchema(
            Connection connection,
            DatabaseMetaData metadata,
            String catalog,
            String schema) throws SQLException {
        try (ResultSet schemas = metadata.getSchemas(catalog, "%")) {
            while (schemas.next()) {
                if (schema.equalsIgnoreCase(schemas.getString("TABLE_SCHEM"))) return;
            }
        }
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + quote(schema));
        }
    }

    private boolean tableExists(DatabaseMetaData metadata, String catalog, String schema, String table)
            throws SQLException {
        try (ResultSet tables = metadata.getTables(catalog, schema, "%", new String[]{"TABLE"})) {
            while (tables.next()) {
                if (table.equalsIgnoreCase(tables.getString("TABLE_NAME"))) return true;
            }
        }
        return false;
    }

    private List<String> addMissingColumns(
            Connection connection,
            DatabaseMetaData metadata,
            String catalog,
            String schema,
            String table,
            List<String> requestedColumns) throws SQLException {
        Set<String> existing = new HashSet<>();
        try (ResultSet columns = metadata.getColumns(catalog, schema, table, "%")) {
            while (columns.next()) existing.add(columns.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
        }
        List<String> added = new ArrayList<>();
        for (String column : missingColumns(requestedColumns, existing)) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("ALTER TABLE " + quote(schema) + "." + quote(table)
                        + " ADD " + quote(column) + " " + columnDefinition(column));
            }
            added.add(column);
        }
        return List.copyOf(added);
    }

    private void validateExistingTableColumns(
            DatabaseMetaData metadata,
            String catalog,
            String schema,
            String table,
            List<String> requestedColumns) throws SQLException {
        Set<String> imported = new HashSet<>();
        requestedColumns.forEach(column -> imported.add(column.toLowerCase(Locale.ROOT)));
        List<String> required = new ArrayList<>();
        try (ResultSet columns = metadata.getColumns(catalog, schema, table, "%")) {
            while (columns.next()) {
                String name = columns.getString("COLUMN_NAME");
                String normalizedName = name.toLowerCase(Locale.ROOT);
                String typeName = columns.getString("TYPE_NAME");
                boolean generated = "YES".equalsIgnoreCase(columns.getString("IS_AUTOINCREMENT"))
                        || "YES".equalsIgnoreCase(columns.getString("IS_GENERATEDCOLUMN"))
                        || "timestamp".equalsIgnoreCase(typeName)
                        || "rowversion".equalsIgnoreCase(typeName);
                if (generated && imported.contains(normalizedName)) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Remove generated database column '" + name + "' from the file; the database creates it");
                }
                boolean nullable = columns.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls;
                boolean hasDefault = columns.getString("COLUMN_DEF") != null;
                if (!imported.contains(normalizedName) && !nullable && !hasDefault && !generated) {
                    required.add(name);
                }
            }
        }
        if (!required.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "The target table requires values for columns not present in the file: "
                            + String.join(", ", required));
        }
    }

    static List<String> missingColumns(List<String> requestedColumns, Set<String> existingColumns) {
        Set<String> known = new HashSet<>();
        existingColumns.forEach(column -> known.add(column.toLowerCase(Locale.ROOT)));
        return requestedColumns.stream()
                .filter(column -> known.add(column.toLowerCase(Locale.ROOT)))
                .toList();
    }

    private void createTable(
            Connection connection,
            String schema,
            String table,
            String generatedKey,
            List<String> columns) throws SQLException {
        List<String> definitions = new ArrayList<>();
        definitions.add(quote(generatedKey) + " BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY");
        columns.forEach(column -> definitions.add(quote(column) + " " + columnDefinition(column)));
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE " + quote(schema) + "." + quote(table)
                    + " (" + String.join(", ", definitions) + ")");
        }
    }

    private void insertRows(
            Connection connection,
            String schema,
            String table,
            List<String> columns,
            List<List<Object>> rows) throws SQLException {
        if (rows.isEmpty()) return;
        SQLServerBulkCopyOptions options = new SQLServerBulkCopyOptions();
        options.setBatchSize(BULK_COPY_BATCH_SIZE);
        options.setUseInternalTransaction(false);
        options.setCheckConstraints(true);
        options.setFireTriggers(true);

        for (int offset = 0; offset < rows.size(); offset += BULK_COPY_BATCH_SIZE) {
            int limit = Math.min(offset + BULK_COPY_BATCH_SIZE, rows.size());
            ImportBulkData batch = new ImportBulkData(columns, rows.subList(offset, limit));
            LOGGER.info("Local-file import writing row batch {}-{} of {}", offset + 1, limit, rows.size());

            try (SQLServerBulkCopy bulkCopy = new SQLServerBulkCopy(connection)) {
                bulkCopy.setDestinationTableName(quote(schema) + "." + quote(table));
                bulkCopy.setBulkCopyOptions(options);
                for (String column : columns) bulkCopy.addColumnMapping(column, column);
                bulkCopy.writeToServer(batch);
            }
            LOGGER.info("Local-file import completed row batch {}-{} of {}", offset + 1, limit, rows.size());
        }
    }

    private static final class ImportBulkData implements ISQLServerBulkData {
        private final List<String> columns;
        private final List<List<Object>> rows;
        private final Set<Integer> columnOrdinals;
        private int currentRow = -1;

        private ImportBulkData(List<String> columns, List<List<Object>> rows) {
            this.columns = columns;
            this.rows = rows;
            this.columnOrdinals = new LinkedHashSet<>();
            for (int ordinal = 1; ordinal <= columns.size(); ordinal++) {
                columnOrdinals.add(ordinal);
            }
        }

        @Override
        public Set<Integer> getColumnOrdinals() {
            return columnOrdinals;
        }

        @Override
        public String getColumnName(int column) {
            return columns.get(column - 1);
        }

        @Override
        public int getColumnType(int column) {
            String name = columns.get(column - 1).toLowerCase(Locale.ROOT);
            if (Set.of("created_date", "modified_date", "deactivated_date").contains(name)) {
                return Types.TIMESTAMP;
            }
            if ("is_active".equals(name)) return Types.BIT;
            return getPrecision(column) > 4000 ? Types.LONGNVARCHAR : Types.NVARCHAR;
        }

        @Override
        public int getPrecision(int column) {
            int type = getColumnTypeWithoutPrecision(column);
            if (type == Types.TIMESTAMP) return 27;
            if (type == Types.BIT) return 1;
            int maxLength = 1;
            for (List<Object> row : rows) {
                Object value = row.get(column - 1);
                if (value != null) maxLength = Math.max(maxLength, value.toString().length());
            }
            return maxLength;
        }

        private int getColumnTypeWithoutPrecision(int column) {
            String name = columns.get(column - 1).toLowerCase(Locale.ROOT);
            if (Set.of("created_date", "modified_date", "deactivated_date").contains(name)) {
                return Types.TIMESTAMP;
            }
            return "is_active".equals(name) ? Types.BIT : Types.NVARCHAR;
        }

        @Override
        public int getScale(int column) {
            return getColumnTypeWithoutPrecision(column) == Types.TIMESTAMP ? 7 : 0;
        }

        @Override
        public Object[] getRowData() {
            return rows.get(currentRow).toArray();
        }

        @Override
        public boolean next() {
            return ++currentRow < rows.size();
        }
    }

    private void migrateImportedTableConstraint() throws SQLException {
        if (importedTableConstraintMigrated) return;
        synchronized (this) {
            if (importedTableConstraintMigrated) return;
            LOGGER.info("Local-file import scanning imported-table registry metadata");
            try (Connection connection = dataSource.getConnection()) {
                DatabaseMetaData metadata = connection.getMetaData();
                requireSqlServer(metadata);
                String catalog = connection.getCatalog();
                String tablePattern = "app_imported_table";
                String escape = metadata.getSearchStringEscape();
                if (escape != null && !escape.isEmpty()) {
                    tablePattern = tablePattern.replace("_", escape + "_");
                }
                try (ResultSet tables = metadata.getTables(catalog, null, tablePattern, new String[]{"TABLE"})) {
                    while (tables.next()) {
                        String schema = tables.getString("TABLE_SCHEM");
                        String table = tables.getString("TABLE_NAME");
                        if (!"app_imported_table".equalsIgnoreCase(table)) continue;
                        Set<String> indexes = new HashSet<>();
                        Set<String> legacyUniqueColumns = new HashSet<>();
                        try (ResultSet indexInfo = metadata.getIndexInfo(catalog, schema, table, true, false)) {
                            while (indexInfo.next()) {
                                String indexName = indexInfo.getString("INDEX_NAME");
                                String columnName = indexInfo.getString("COLUMN_NAME");
                                if (indexName != null) indexes.add(indexName.toLowerCase(Locale.ROOT));
                                if ("uq_app_imported_table_schema_name".equalsIgnoreCase(indexName)
                                        && columnName != null) {
                                    legacyUniqueColumns.add(columnName.toLowerCase(Locale.ROOT));
                                }
                            }
                        }
                        if (legacyUniqueColumns.containsAll(Set.of("schema_name", "table_name"))
                                && !legacyUniqueColumns.contains("database_name")) {
                            LOGGER.info("Local-file import replacing legacy registry constraint");
                            boolean constraint = isUniqueConstraint(connection, schema, table);
                            String tableSql = quote(schema) + "." + quote(table);
                            try (Statement statement = connection.createStatement()) {
                                statement.execute(constraint
                                        ? "ALTER TABLE " + tableSql + " DROP CONSTRAINT "
                                                + quote("uq_app_imported_table_schema_name")
                                        : "DROP INDEX " + quote("uq_app_imported_table_schema_name")
                                                + " ON " + tableSql);
                            }
                            indexes.remove("uq_app_imported_table_schema_name");
                        }
                        if (!indexes.contains("uq_app_imported_table_database_schema_table")) {
                            LOGGER.info("Local-file import creating database-scoped registry constraint");
                            try (Statement statement = connection.createStatement()) {
                                statement.execute("ALTER TABLE " + quote(schema) + "." + quote(table)
                                        + " ADD CONSTRAINT "
                                        + quote("uq_app_imported_table_database_schema_table")
                                        + " UNIQUE ([database_name], [schema_name], [table_name])");
                            }
                        }
                    }
                }
                importedTableConstraintMigrated = true;
                LOGGER.info("Local-file import registry metadata check completed");
            }
        }
    }

    private boolean isUniqueConstraint(Connection connection, String schema, String table) throws SQLException {
        String sql = "SELECT 1 FROM sys.key_constraints kc "
                + "JOIN sys.tables t ON t.object_id = kc.parent_object_id "
                + "JOIN sys.schemas s ON s.schema_id = t.schema_id "
                + "WHERE kc.name = ? AND s.name = ? AND t.name = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, "uq_app_imported_table_schema_name");
            statement.setString(2, schema);
            statement.setString(3, table);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    private List<String> validateColumns(List<String> suppliedColumns) {
        if (suppliedColumns == null || suppliedColumns.isEmpty() || suppliedColumns.size() > MAX_COLUMNS) {
            throw badRequest("Imported tables must contain between 1 and 512 columns");
        }
        Set<String> names = new HashSet<>();
        List<String> columns = new ArrayList<>(suppliedColumns.size());
        for (String supplied : suppliedColumns) {
            if (supplied == null || supplied.isBlank() || supplied.length() > 128) {
                throw badRequest("Column names must contain between 1 and 128 characters");
            }
            String column = supplied.trim();
            if (!names.add(column.toLowerCase(Locale.ROOT))) {
                throw badRequest("Column names must be unique");
            }
            columns.add(column);
        }
        return columns;
    }

    private List<List<String>> validateRows(List<List<String>> suppliedRows, int columnCount) {
        if (suppliedRows == null || suppliedRows.size() > MAX_ROWS) {
            throw badRequest("Imported tables can contain at most 25,000 data rows");
        }
        List<List<String>> rows = new ArrayList<>(suppliedRows.size());
        for (List<String> row : suppliedRows) {
            if (row == null || row.size() != columnCount || row.stream().anyMatch(value -> value == null)) {
                throw badRequest("Every data row must contain a value for each imported column");
            }
            rows.add(List.copyOf(row));
        }
        return rows;
    }

    private List<String> importColumns(List<String> sourceColumns) {
        List<String> columns = new ArrayList<>();
        for (String column : sourceColumns) {
            if (!GENERATED_COLUMN_NAMES.contains(column.toLowerCase(Locale.ROOT))) {
                columns.add(column);
            }
        }
        columns.addAll(GENERATED_COLUMNS);
        return List.copyOf(columns);
    }

    private List<List<Object>> enrichRows(
            ImportInput input,
            List<String> importColumns,
            String createdBy,
            Timestamp createdAt) {
        List<List<Object>> rows = new ArrayList<>(input.rows().size());
        for (int rowIndex = 0; rowIndex < input.rows().size(); rowIndex++) {
            List<String> sourceRow = input.rows().get(rowIndex);
            List<Object> row = new ArrayList<>(importColumns.size());
            for (String column : importColumns) {
                switch (column.toLowerCase(Locale.ROOT)) {
                    case "excel_file_name" -> row.add(input.sourceFileName());
                    case "excel_full_path" -> row.add(input.sourceFilePath());
                    case "created_date" -> row.add(createdAt);
                    case "created_by" -> row.add(createdBy);
                    case "modified_date", "modified_by" -> row.add(null);
                    case "deactivated_date" -> row.add(input.activeStates().get(rowIndex) ? null : createdAt);
                    case "deactivated_by" -> row.add(input.activeStates().get(rowIndex) ? null : createdBy);
                    case "is_active" -> row.add(input.activeStates().get(rowIndex));
                    default -> row.add(sourceRow.get(findColumnIndex(input.columns(), column)));
                }
            }
            rows.add(row);
        }
        return rows;
    }

    private int findColumnIndex(List<String> columns, String columnName) {
        for (int index = 0; index < columns.size(); index++) {
            if (columns.get(index).equalsIgnoreCase(columnName)) return index;
        }
        throw new IllegalStateException("Import column is not present in the source file: " + columnName);
    }

    private String columnDefinition(String column) {
        return switch (column.toLowerCase(Locale.ROOT)) {
            case "excel_file_name" -> "NVARCHAR(260) NULL";
            case "excel_full_path" -> "NVARCHAR(2048) NULL";
            case "created_by", "modified_by", "deactivated_by" -> "NVARCHAR(100) NULL";
            case "created_date", "modified_date", "deactivated_date" -> "DATETIME2(7) NULL";
            case "is_active" -> "BIT NOT NULL DEFAULT (1)";
            default -> "NVARCHAR(MAX) NULL";
        };
    }

    private String sourceFileName(String value, String table) {
        String fileName = value == null || value.isBlank() ? table : value.trim();
        String normalized = fileName.replace('\\', '/');
        fileName = normalized.substring(normalized.lastIndexOf('/') + 1);
        if (fileName.length() > 260) throw badRequest("Source file names must not exceed 260 characters");
        return fileName;
    }

    private String sourceFilePath(String value) {
        if (value == null || value.isBlank()) return null;
        String path = value.trim();
        if (path.length() > 2048) throw badRequest("Source file paths must not exceed 2,048 characters");
        return path;
    }

    private String validateDatabase(String value) {
        String database = value == null ? "" : value.trim();
        if (database.isEmpty() || database.length() > 128
                || SYSTEM_DATABASES.contains(database.toLowerCase(Locale.ROOT))) {
            throw badRequest("Select an accessible database");
        }
        return database;
    }

    private String validateIdentifier(String value, String label) {
        String identifier = value == null ? "" : value.trim();
        if (!IDENTIFIER.matcher(identifier).matches()) {
            throw badRequest(label + " names must start with a letter or underscore and contain only letters, numbers, and underscores (up to 128 characters)");
        }
        return identifier;
    }

    private String generatedKeyName(List<String> columns) {
        Set<String> names = new HashSet<>();
        columns.forEach(column -> names.add(column.toLowerCase(Locale.ROOT)));
        String candidate = GENERATED_KEY_BASE;
        int suffix = 2;
        while (names.contains(candidate.toLowerCase(Locale.ROOT))) {
            candidate = GENERATED_KEY_BASE + "_" + suffix++;
        }
        return candidate;
    }

    private String quote(String identifier) {
        return "[" + identifier.replace("]", "]]") + "]";
    }

    private void requireSqlServer(DatabaseMetaData metadata) throws SQLException {
        if (!metadata.getDatabaseProductName().toLowerCase(Locale.ROOT).contains("microsoft sql server")) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_IMPLEMENTED,
                    "File imports are currently supported for SQL Server connections");
        }
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException databaseError(String message, SQLException cause) {
        return new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, message, cause);
    }
}

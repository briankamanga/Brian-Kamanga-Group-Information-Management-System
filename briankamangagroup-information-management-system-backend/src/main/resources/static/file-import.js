const state = {
  files: [],
  pendingFiles: [],
  fileLoadSequence: 0,
  currentUser: "",
  tables: [],
  importTargets: null,
  activeTableIndex: 0,
  activeRowIndex: null,
  saveMode: "single",
  page: 0,
  pageSize: 50,
  canRead: false,
  canCreate: false,
  canUpdate: false,
  canDelete: false,
  toastTimer: null
};

const byId = (id) => document.getElementById(id);
const rowDialog = byId("file-row-dialog");
const saveTableDialog = byId("save-table-dialog");
const actionConfirmDialog = byId("action-confirm-dialog");
const createSchemaValue = "__create_new_schema__";
const generatedColumns = [
  "excel_file_name",
  "excel_full_path",
  "created_date",
  "created_by",
  "modified_date",
  "modified_by",
  "deactivated_date",
  "deactivated_by",
  "is_active"
];
const generatedColumnNames = new Set(generatedColumns);

function localDateTime() {
  const now = new Date();
  return new Date(now.getTime() - now.getTimezoneOffset() * 60_000)
    .toISOString()
    .slice(0, 19);
}

function columnIndex(table, name) {
  return table.columns.findIndex((column) => column.toLowerCase() === name);
}

function ensureGeneratedColumns(table) {
  const existing = new Set(table.columns.map((column) => column.toLowerCase()));
  for (const column of generatedColumns) {
    if (!existing.has(column)) table.columns.push(column);
  }
  const now = localDateTime();
  table.rows = table.rows.map((sourceRow) => {
    const row = Array.from({ length: table.columns.length }, (_, index) => sourceRow[index] ?? "");
    const setIfBlank = (name, value) => {
      const index = columnIndex(table, name);
      if (!row[index]) row[index] = value;
    };
    row[columnIndex(table, "excel_file_name")] = table.sourceFileName || "";
    row[columnIndex(table, "excel_full_path")] = table.sourceFilePath || "";
    setIfBlank("created_date", now);
    setIfBlank("created_by", state.currentUser);
    setIfBlank("modified_date", "");
    setIfBlank("modified_by", "");
    setIfBlank("deactivated_date", "");
    setIfBlank("deactivated_by", "");
    setIfBlank("is_active", "true");
    return row;
  });
}

function setGeneratedValue(table, row, name, value) {
  const index = columnIndex(table, name);
  if (index >= 0) row[index] = value;
}

function initializeNewRow(table, row) {
  const now = localDateTime();
  setGeneratedValue(table, row, "excel_file_name", table.sourceFileName || "");
  setGeneratedValue(table, row, "excel_full_path", table.sourceFilePath || "");
  setGeneratedValue(table, row, "created_date", now);
  setGeneratedValue(table, row, "created_by", state.currentUser);
  setGeneratedValue(table, row, "modified_date", "");
  setGeneratedValue(table, row, "modified_by", "");
  setGeneratedValue(table, row, "deactivated_date", "");
  setGeneratedValue(table, row, "deactivated_by", "");
  setGeneratedValue(table, row, "is_active", "true");
}

function showToast(message) {
  const toast = byId("import-toast");
  toast.textContent = message;
  toast.classList.add("visible");
  window.clearTimeout(state.toastTimer);
  state.toastTimer = window.setTimeout(() => toast.classList.remove("visible"), 3500);
}

function showAlert(message) {
  const alert = byId("import-alert");
  alert.textContent = message;
  alert.classList.remove("success", "partial");
  alert.setAttribute("role", "alert");
  alert.classList.remove("hidden");
}

function showImportResults(outcomes) {
  const alert = byId("import-alert");
  const successful = outcomes.filter((outcome) => outcome.result).length;
  const allSuccessful = successful === outcomes.length;
  alert.classList.toggle("success", allSuccessful);
  alert.classList.toggle("partial", !allSuccessful);
  alert.setAttribute("role", allSuccessful ? "status" : "alert");
  alert.replaceChildren();

  const heading = document.createElement("strong");
  heading.textContent = allSuccessful
    ? successful === 1
      ? "Synchronization completed successfully."
      : `Synchronized ${successful} worksheets successfully.`
    : `${successful} of ${outcomes.length} worksheets synchronized; ${outcomes.length - successful} failed.`;
  const list = document.createElement("ul");
  list.className = "import-result-list";
  for (const outcome of outcomes) {
    const item = document.createElement("li");
    item.className = outcome.result ? "import-result-success" : "import-result-failure";
    item.textContent = outcome.result
      ? `${outcome.worksheet} → ${outcome.result.database}.${outcome.result.schema}.${outcome.result.table}: `
        + `${outcome.result.rowsInserted} inserted, ${outcome.result.rowsUpdated} updated, `
        + `${outcome.result.rowsUnchanged} unchanged, ${outcome.result.rowsDeleted} deleted`
        + (outcome.result.columnsAdded.length
          ? `; added columns: ${outcome.result.columnsAdded.join(", ")}`
          : "")
      : `${outcome.worksheet} → ${outcome.targetTable}: ${outcome.error}`;
    list.append(item);
  }
  alert.append(heading, list);
  alert.classList.remove("hidden");
}

function confirmAction(title, message, confirmLabel = "Confirm", danger = false) {
  byId("action-confirm-title").textContent = title;
  byId("action-confirm-message").textContent = message;
  const confirmButton = byId("action-confirm-accept");
  confirmButton.textContent = confirmLabel;
  confirmButton.classList.toggle("button-danger", danger);
  confirmButton.classList.toggle("button-primary", !danger);
  actionConfirmDialog.returnValue = "";
  return new Promise((resolve) => {
    actionConfirmDialog.addEventListener(
      "close",
      () => resolve(actionConfirmDialog.returnValue === "confirm"),
      { once: true }
    );
    actionConfirmDialog.showModal();
  });
}

async function csrfToken() {
  const cookie = document.cookie.split("; ").find((item) => item.startsWith("XSRF-TOKEN="));
  if (cookie) return decodeURIComponent(cookie.slice("XSRF-TOKEN=".length));
  const response = await fetch("/api/auth/csrf");
  if (!response.ok) throw new Error("Could not start a secure request.");
  return (await response.json()).token;
}

async function apiRequest(path, options = {}) {
  const method = (options.method || "GET").toUpperCase();
  const defaultTimeout = path.endsWith("/local-file/save") ? 0 : 60_000;
  const { timeoutMs = defaultTimeout, ...fetchOptions } = options;
  const headers = { ...options.headers };
  if (!["GET", "HEAD", "OPTIONS"].includes(method)) {
    headers["X-XSRF-TOKEN"] = await csrfToken();
  }
  const controller = new AbortController();
  const timeout = timeoutMs > 0 ? window.setTimeout(() => controller.abort(), timeoutMs) : null;
  try {
    const response = await fetch(path, {
      ...fetchOptions,
      method,
      headers,
      signal: controller.signal,
      credentials: "same-origin"
    });
    if (!response.ok) {
      const body = await response.json().catch(() => null);
      const missingPreview = response.status === 404
        && path === "/api/database/local-file/preview";
      const message = missingPreview
        ? "The backend does not expose the synchronization preview endpoint. Rebuild and restart the backend, then reload this page."
        : body?.detail || body?.message || body?.error || `Request failed (${response.status})`;
      const error = new Error(message);
      error.status = response.status;
      throw error;
    }
    if (response.status === 204) return null;
    return response.json();
  } catch (error) {
    if (error.name === "AbortError") {
      if (path.endsWith("/local-file/save")) {
        throw new Error("The import request was interrupted before the server confirmed completion. Check the target table before retrying.");
      }
      throw new Error("The server did not finish the request within 60 seconds. Check the database and backend logs before retrying.");
    }
    throw error;
  } finally {
    if (timeout !== null) window.clearTimeout(timeout);
  }
}

function activeTable() {
  return state.tables[state.activeTableIndex] || null;
}

function sourceForTable(table) {
  return state.files.find((source) => source.id === table?.sourceId) || null;
}

function isWorkbookFile(fileName) {
  return /\.(xlsx|xls)$/i.test(fileName || "");
}

function escapeIdentifier(value) {
  const identifier = String(value || "")
    .trim()
    .replace(/[^A-Za-z0-9_]/g, "_")
    .replace(/_+/g, "_")
    .replace(/^([^A-Za-z_])/, "_$1")
    .slice(0, 128);
  return identifier || "ImportedTable";
}

function renderWorksheetTabs() {
  const tabs = byId("worksheet-list");
  tabs.replaceChildren();
  state.tables.forEach((table, index) => {
    const button = document.createElement("button");
    button.type = "button";
    button.className = `worksheet-tab${index === state.activeTableIndex ? " active" : ""}`;
    button.setAttribute("role", "tab");
    button.setAttribute("aria-selected", String(index === state.activeTableIndex));
    const name = document.createElement("strong");
    name.textContent = table.name;
    const source = document.createElement("small");
    source.textContent = table.sourceFilePath || table.sourceFileName || "";
    button.append(name, source);
    button.addEventListener("click", () => {
      state.activeTableIndex = index;
      state.page = 0;
      renderWorkspace();
    });
    tabs.append(button);
  });
}

function filteredRows() {
  const table = activeTable();
  const query = byId("file-search").value.trim().toLocaleLowerCase();
  if (!query) return (table?.rows || []).map((row, index) => ({ row, index }));
  return (table?.rows || [])
    .map((row, index) => ({ row, index }))
    .filter(({ row }) => row.some((value) => String(value).toLocaleLowerCase().includes(query)));
}

function renderTableRows() {
  const table = activeTable();
  const head = byId("file-table-head");
  const body = byId("file-table-body");
  head.replaceChildren();
  body.replaceChildren();
  if (!table) return;

  const headerRow = document.createElement("tr");
  for (const column of table.columns) {
    const cell = document.createElement("th");
    cell.scope = "col";
    cell.textContent = column;
    headerRow.append(cell);
  }
  const actionsHeader = document.createElement("th");
  actionsHeader.scope = "col";
  actionsHeader.textContent = "ACTIONS";
  headerRow.append(actionsHeader);
  head.append(headerRow);

  const rows = filteredRows();
  const pageCount = Math.max(1, Math.ceil(rows.length / state.pageSize));
  state.page = Math.min(state.page, pageCount - 1);
  const start = state.page * state.pageSize;
  for (const { row, index } of rows.slice(start, start + state.pageSize)) {
    const rowElement = document.createElement("tr");
    row.forEach((value) => {
      const cell = document.createElement("td");
      cell.textContent = value || "—";
      cell.title = value || "";
      rowElement.append(cell);
    });
    const actions = document.createElement("td");
    const actionGroup = document.createElement("div");
    actionGroup.className = "file-row-actions";
    const activeIndex = columnIndex(table, "is_active");
    const activeLabel = document.createElement("label");
    activeLabel.className = "file-row-active";
    const active = document.createElement("input");
    active.type = "checkbox";
    active.checked = activeIndex < 0 || !["false", "0", "no"].includes(
      String(row[activeIndex]).trim().toLowerCase()
    );
    active.disabled = !state.canUpdate;
    active.setAttribute("aria-label", `${active.checked ? "Deactivate" : "Activate"} row ${index + 1}`);
    active.addEventListener("change", () => setRowActive(index, active));
    activeLabel.append(active, document.createTextNode("Active"));
    const edit = document.createElement("button");
    edit.type = "button";
    edit.className = "file-row-action";
    edit.textContent = "Edit";
    edit.disabled = !state.canUpdate;
    edit.addEventListener("click", () => openRowDialog(index));
    const remove = document.createElement("button");
    remove.type = "button";
    remove.className = "file-row-action danger";
    remove.textContent = "Delete";
    remove.disabled = !state.canDelete;
    remove.addEventListener("click", () => deleteRow(index));
    actionGroup.append(activeLabel, edit, remove);
    actions.append(actionGroup);
    rowElement.append(actions);
    body.append(rowElement);
  }

  const end = Math.min(start + state.pageSize, rows.length);
  byId("file-page-status").textContent = rows.length
    ? `Showing ${start + 1}–${end} of ${rows.length} matching rows`
    : "Showing 0 rows";
  byId("file-page-number").textContent = `Page ${state.page + 1} of ${pageCount}`;
  byId("file-previous-page").disabled = state.page === 0;
  byId("file-next-page").disabled = state.page + 1 >= pageCount;
  byId("file-table-empty").classList.toggle("hidden", rows.length > 0);
}

async function setRowActive(rowIndex, checkbox) {
  const table = activeTable();
  if (!table || !state.canUpdate) return;
  const activeColumn = columnIndex(table, "is_active");
  if (activeColumn < 0) return;
  const active = checkbox.checked;
  checkbox.disabled = true;
  const confirmed = await confirmAction(
    active ? "Activate row?" : "Deactivate row?",
    `${active ? "Activate" : "Deactivate"} this row in the ${table.name} file workspace? This changes the staged data only.`,
    active ? "Activate row" : "Deactivate row"
  );
  if (!confirmed) {
    checkbox.checked = !active;
    checkbox.disabled = false;
    return;
  }
  const row = table.rows[rowIndex];
  const changedAt = localDateTime();
  row[activeColumn] = String(active);
  setGeneratedValue(table, row, "modified_date", changedAt);
  setGeneratedValue(table, row, "modified_by", state.currentUser);
  setGeneratedValue(table, row, "deactivated_date", active ? "" : changedAt);
  setGeneratedValue(table, row, "deactivated_by", active ? "" : state.currentUser);
  renderWorkspace();
}

function renderWorkspace() {
  const table = activeTable();
  if (!table) return;
  const source = sourceForTable(table);
  renderWorksheetTabs();
  byId("workspace-file-title").textContent = state.files.length === 1
    ? state.files[0].fileName
    : `${state.files.length} files loaded`;
  byId("file-table-summary").textContent =
    `${state.tables.length} worksheet${state.tables.length === 1 ? "" : "s"} or table${state.tables.length === 1 ? "" : "s"} from `
    + `${state.files.length} file${state.files.length === 1 ? "" : "s"}`;
  byId("active-table-title").textContent = table.name;
  byId("active-table-summary").textContent =
    `${table.rows.length} rows · ${table.columns.length} columns`;
  byId("save-to-database").disabled = !state.canCreate || !state.canUpdate;
  byId("save-worksheets").disabled = !state.canCreate || !state.canUpdate;
  byId("save-worksheets").classList.toggle("hidden", state.tables.length < 2);
  byId("add-file-row").disabled = !state.canCreate;
  const isWorkbook = isWorkbookFile(source?.fileName);
  byId("download-workbook").classList.toggle("hidden", !isWorkbook);
  byId("download-workbook").disabled = !isWorkbook || !source?.file;
  byId("download-workbook").textContent = state.files.length > 1
    ? `Download ${source?.fileName || "workbook"}`
    : "Download updated Excel";
  renderTableRows();
}

function openRowDialog(rowIndex = null) {
  const table = activeTable();
  if (!table) return;
  if (rowIndex === null && !state.canCreate) return;
  if (rowIndex !== null && !state.canUpdate) return;
  state.activeRowIndex = rowIndex;
  byId("file-row-dialog-title").textContent = rowIndex === null ? "Add row" : "Edit row";
  byId("file-row-error").classList.add("hidden");
  const fieldContainer = byId("file-row-fields");
  fieldContainer.replaceChildren();
  const databaseOnly = new Set((table.databaseOnlyColumns || []).map((column) => column.toLowerCase()));
  table.columns.forEach((column, index) => {
    if (generatedColumnNames.has(column.toLowerCase()) || databaseOnly.has(column.toLowerCase())) return;
    const label = document.createElement("label");
    label.className = "field-control full-width";
    const caption = document.createElement("span");
    caption.textContent = column;
    const input = document.createElement("input");
    input.type = "text";
    input.dataset.columnIndex = String(index);
    input.value = rowIndex === null ? "" : table.rows[rowIndex][index];
    label.append(caption, input);
    fieldContainer.append(label);
  });
  rowDialog.showModal();
  fieldContainer.querySelector("input")?.focus();
}

async function saveRow(event) {
  event?.preventDefault();
  const table = activeTable();
  if (!table) return;
  if (!byId("file-row-form").reportValidity()) return;
  const isEdit = state.activeRowIndex !== null;
  const row = isEdit ? [...table.rows[state.activeRowIndex]] : Array(table.columns.length).fill("");
  for (const input of byId("file-row-fields").querySelectorAll("input")) {
    row[Number(input.dataset.columnIndex)] = input.value;
  }
  const confirmed = await confirmAction(
    isEdit ? "Confirm row update" : "Confirm new row",
    `${isEdit ? "Update" : "Add"} this row in the ${table.name} file workspace? This changes the staged data only.`,
    isEdit ? "Update row" : "Add row"
  );
  if (!confirmed) return;
  if (!isEdit) {
    initializeNewRow(table, row);
    table.rows.push(row);
  } else {
    setGeneratedValue(table, row, "modified_date", localDateTime());
    setGeneratedValue(table, row, "modified_by", state.currentUser);
    table.rows[state.activeRowIndex] = row;
  }
  rowDialog.close();
  state.page = Math.max(0, Math.ceil(filteredRows().length / state.pageSize) - 1);
  renderWorkspace();
}

async function deleteRow(index) {
  if (!state.canDelete) return;
  const table = activeTable();
  const confirmed = await confirmAction(
    "Delete staged row?",
    `Remove this row from ${table.name}? The source file and database will not change until you save or import.`,
    "Delete row",
    true
  );
  if (!confirmed) return;
  table.rows.splice(index, 1);
  renderWorkspace();
}

function fileExtension(file) {
  return file.name.split(".").pop().toLowerCase();
}

function fileIdentity(file) {
  return `${file.webkitRelativePath || file.name}\u0000${file.size}\u0000${file.lastModified}`;
}

function formatFileSize(bytes) {
  return bytes < 1024 * 1024
    ? `${Math.max(1, Math.round(bytes / 1024))} KB`
    : `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function isLoadedFile(file) {
  const identity = fileIdentity(file);
  return state.files.some((source) => source.identity === identity);
}

function selectedPendingFiles() {
  return state.pendingFiles.filter((entry) => entry.selected && !isLoadedFile(entry.file));
}

function updateFileSelectionSummary() {
  const selected = selectedPendingFiles().length;
  const count = byId("file-selection-count");
  count.textContent = `${selected} of ${state.pendingFiles.length} file${state.pendingFiles.length === 1 ? "" : "s"} selected`;
  byId("selected-file-name").textContent = selected
    ? `${selected} file${selected === 1 ? "" : "s"} selected`
    : "Choose Excel, CSV, or text files";
  byId("open-file").disabled = selected === 0 || !state.canRead;
  byId("open-file").textContent = selected > 1 ? `Open ${selected} files →` : "Open selected file →";
  const needsDelimiter = selectedPendingFiles()
    .some((entry) => ["txt", "tsv"].includes(fileExtension(entry.file)));
  byId("delimiter-control").classList.toggle("hidden", !needsDelimiter);
  if (!needsDelimiter) byId("custom-delimiter-control").classList.add("hidden");
  const entries = [...byId("file-selection-list")
    .querySelectorAll(".file-selection-check:not(:disabled)")];
  const selectedCount = entries.filter((checkbox) => checkbox.checked).length;
  const selectAll = byId("select-all-files");
  selectAll.checked = entries.length > 0 && selectedCount === entries.length;
  selectAll.indeterminate = selectedCount > 0 && selectedCount < entries.length;
}

function renderPendingFiles() {
  const panel = byId("file-selection-panel");
  const list = byId("file-selection-list");
  list.replaceChildren();
  panel.classList.toggle("hidden", state.pendingFiles.length === 0);
  state.pendingFiles.forEach((entry, index) => {
    const label = document.createElement("label");
    label.className = "file-selection-item";
    const checkbox = document.createElement("input");
    checkbox.type = "checkbox";
    checkbox.className = "file-selection-check";
    checkbox.dataset.fileIndex = String(index);
    checkbox.checked = entry.selected;
    checkbox.disabled = isLoadedFile(entry.file);
    const details = document.createElement("span");
    const name = document.createElement("strong");
    name.textContent = entry.file.name;
    const path = entry.file.webkitRelativePath || `${fileExtension(entry.file).toUpperCase()} · ${formatFileSize(entry.file.size)}`;
    const metadata = document.createElement("small");
    metadata.textContent = isLoadedFile(entry.file) ? `${path} · Already open` : path;
    details.append(name, metadata);
    label.append(checkbox, details);
    list.append(label);
    checkbox.addEventListener("change", () => {
      entry.selected = checkbox.checked;
      updateFileSelectionSummary();
    });
  });
  updateFileSelectionSummary();
}

function addPendingFiles(files) {
  const identities = new Set(state.pendingFiles.map((entry) => fileIdentity(entry.file)));
  state.files.forEach((source) => identities.add(source.identity));
  let unsupported = 0;
  let tooLarge = 0;
  for (const file of files) {
    const extension = fileExtension(file);
    if (!["xlsx", "xls", "csv", "txt", "tsv"].includes(extension)) {
      unsupported++;
      continue;
    }
    if (file.size > 10 * 1024 * 1024) {
      tooLarge++;
      continue;
    }
    const identity = fileIdentity(file);
    if (identities.has(identity)) continue;
    identities.add(identity);
    state.pendingFiles.push({ file, selected: true });
  }
  const notes = [];
  if (unsupported) notes.push(`${unsupported} unsupported file${unsupported === 1 ? " was" : "s were"} skipped.`);
  if (tooLarge) notes.push(`${tooLarge} file${tooLarge === 1 ? " exceeds" : "s exceed"} the 10 MB limit and were skipped.`);
  byId("file-selection-note").textContent = notes.join(" ");
  byId("file-selection-note").classList.toggle("hidden", notes.length === 0 || state.pendingFiles.length === 0);
  renderPendingFiles();
  if (notes.length && state.pendingFiles.length === 0) {
    showAlert(`No files were added. ${notes.join(" ")}`);
  } else {
    byId("import-alert").classList.add("hidden");
  }
}

async function parseLocalFile(file, delimiter) {
  const formData = new FormData();
  formData.append("file", file);
  if (["txt", "tsv"].includes(fileExtension(file))) formData.append("delimiter", delimiter);
  const response = await fetch("/api/database/local-file/parse", {
    method: "POST",
    headers: { "X-XSRF-TOKEN": await csrfToken() },
    body: formData,
    credentials: "same-origin"
  });
  if (!response.ok) {
    const body = await response.json().catch(() => null);
    if (response.status === 401) {
      window.location.replace("/login.html");
      const error = new Error("Your session has expired.");
      error.status = 401;
      throw error;
    }
    throw new Error(body?.detail || body?.message || body?.error || `Could not open file (${response.status})`);
  }
  return response.json();
}

async function openFile() {
  const files = selectedPendingFiles().map((entry) => entry.file);
  if (!files.length) return;
  if (!state.canRead) {
    showAlert("Your account does not have permission to open data files.");
    return;
  }
  let delimiter = byId("delimiter").value;
  if (delimiter === "custom") delimiter = byId("custom-delimiter").value;
  if (files.some((file) => ["txt", "tsv"].includes(fileExtension(file))) && !delimiter) {
    showAlert("Specify the delimiter used by the selected text files.");
    return;
  }

  const button = byId("open-file");
  const loadedTables = [];
  const failures = [];
  button.disabled = true;
  byId("import-alert").classList.add("hidden");
  try {
    for (let index = 0; index < files.length; index++) {
      const file = files[index];
      button.textContent = `Opening ${index + 1} of ${files.length}…`;
      try {
        const dataset = await parseLocalFile(file, delimiter);
        if (!dataset || !Array.isArray(dataset.tables)) {
          throw new Error("The parser returned an invalid file response.");
        }
        const source = {
          id: `source-${++state.fileLoadSequence}`,
          identity: fileIdentity(file),
          file,
          fileName: dataset.fileName || file.name,
          filePath: file.webkitRelativePath || ""
        };
        state.files.push(source);
        for (const table of dataset.tables) {
          table.sourceId = source.id;
          table.sourceFileName = source.fileName;
          table.sourceFilePath = source.filePath;
          ensureGeneratedColumns(table);
          loadedTables.push(table);
        }
      } catch (error) {
        if (error.status === 401) return;
        failures.push(`${file.name}: ${error.message}`);
      }
    }

    if (loadedTables.length) {
      state.tables.push(...loadedTables);
      state.activeTableIndex = Math.max(0, state.tables.length - loadedTables.length);
      state.page = 0;
      byId("file-search").value = "";
      byId("file-data-section").classList.remove("hidden");
      renderWorkspace();
      byId("file-data-section").scrollIntoView({ behavior: "smooth", block: "start" });
      renderPendingFiles();
    }
    if (failures.length) {
      showAlert(`${loadedTables.length ? "Some files could not be opened. " : ""}${failures.slice(0, 5).join(" · ")}`
        + (failures.length > 5 ? ` · and ${failures.length - 5} more` : ""));
    } else if (loadedTables.length) {
      showToast(`Opened ${files.length} file${files.length === 1 ? "" : "s"} successfully.`);
    }
  } finally {
    button.disabled = false;
    updateFileSelectionSummary();
  }
}

async function loadImportTargets() {
  if (!state.importTargets) {
    state.importTargets = await apiRequest("/api/database/local-file/targets");
  }
  const databaseSelect = byId("target-database");
  databaseSelect.replaceChildren();
  for (const database of state.importTargets.databases) {
    const option = document.createElement("option");
    option.value = database.name;
    option.textContent = database.name;
    databaseSelect.append(option);
  }
  if (state.importTargets.currentDatabase
      && [...databaseSelect.options].some((option) => option.value === state.importTargets.currentDatabase)) {
    databaseSelect.value = state.importTargets.currentDatabase;
  }
  updateSchemaOptions();
}

function updateSchemaOptions() {
  const database = state.importTargets?.databases.find(
    (item) => item.name === byId("target-database").value
  );
  const schemas = database?.schemas || [];
  populateSchemaOptions(
    byId("target-schema"),
    byId("target-new-schema-field"),
    byId("target-new-schema"),
    schemas
  );
  for (const schemaSelect of byId("worksheet-import-list").querySelectorAll(".worksheet-schema-select")) {
    const index = schemaSelect.dataset.tableIndex;
    populateSchemaOptions(
      schemaSelect,
      byId("worksheet-import-list")
        .querySelector(`.worksheet-new-schema-field[data-table-index="${index}"]`),
      byId("worksheet-import-list")
        .querySelector(`.worksheet-new-schema[data-table-index="${index}"]`),
      schemas
    );
  }
}

function populateSchemaOptions(select, newSchemaField, newSchemaInput, schemas) {
  const previous = select.value;
  select.replaceChildren();
  for (const schema of schemas) {
    const option = document.createElement("option");
    option.value = schema;
    option.textContent = schema;
    select.append(option);
  }
  const createOption = document.createElement("option");
  createOption.value = createSchemaValue;
  createOption.textContent = "＋ Create a new schema…";
  select.append(createOption);

  const matchingSchema = schemas.find((schema) => schema.toLowerCase() === previous.toLowerCase());
  if (matchingSchema) {
    select.value = matchingSchema;
  } else if (previous === createSchemaValue) {
    select.value = createSchemaValue;
  } else {
    select.value = schemas.find((schema) => schema.toLowerCase() === "dbo")
      || schemas[0]
      || createSchemaValue;
  }
  syncNewSchemaField(select, newSchemaField, newSchemaInput);
}

function syncNewSchemaField(select, field, input) {
  const creatingSchema = select.value === createSchemaValue;
  const worksheetCheckbox = select.closest(".worksheet-import-row")
    ?.querySelector(".worksheet-import-selected");
  const enabled = worksheetCheckbox
    ? state.saveMode === "multiple" && worksheetCheckbox.checked
    : state.saveMode !== "multiple";
  select.disabled = !enabled;
  field.classList.toggle("hidden", !creatingSchema || !enabled);
  input.disabled = !creatingSchema || !enabled;
  input.required = creatingSchema && enabled;
}

function populateKeyOptions(select, table) {
  const selected = table.matchKeyColumns || [];
  select.replaceChildren();
  table.columns.forEach((column) => {
    const normalized = column.toLowerCase();
    if (generatedColumnNames.has(normalized)
        || (table.databaseOnlyColumns || []).some((name) => name.toLowerCase() === normalized)) return;
    const option = document.createElement("option");
    option.value = column;
    option.textContent = column;
    option.selected = selected.some((name) => name.toLowerCase() === normalized);
    select.append(option);
  });
}

function selectedKeyColumns(select, table) {
  if (select?.selectedOptions) {
    return [...select.selectedOptions].map((option) => option.value);
  }
  return Array.isArray(table?.matchKeyColumns) ? [...table.matchKeyColumns] : [];
}

function syncWorksheetControls(checkbox, schemaSelect, schemaField, newSchemaInput, keySelect, targetName) {
  const enabled = state.saveMode === "multiple" && checkbox.checked;
  syncNewSchemaField(schemaSelect, schemaField, newSchemaInput);
  keySelect.disabled = !enabled;
  keySelect.required = enabled;
  targetName.disabled = !enabled;
}

function updateSelectAllWorksheets() {
  const boxes = [...byId("worksheet-import-list").querySelectorAll(".worksheet-import-selected")];
  const selectedCount = boxes.filter((box) => box.checked).length;
  const selectAll = byId("select-all-worksheets");
  byId("worksheet-selection-count").textContent = `${selectedCount} of ${boxes.length} selected`;
  selectAll.checked = boxes.length > 0 && selectedCount === boxes.length;
  selectAll.indeterminate = selectedCount > 0 && selectedCount < boxes.length;
}

function renderWorksheetImportOptions() {
  const list = byId("worksheet-import-list");
  list.replaceChildren();
  const nameCounts = new Map();
  state.tables.forEach((table) => {
    const key = table.name.toLowerCase();
    nameCounts.set(key, (nameCounts.get(key) || 0) + 1);
  });
  state.tables.forEach((table, index) => {
    const source = sourceForTable(table);
    const row = document.createElement("div");
    row.className = "worksheet-import-row";
    const label = document.createElement("label");
    label.className = "worksheet-import-check";
    const checkbox = document.createElement("input");
    checkbox.type = "checkbox";
    checkbox.className = "worksheet-import-selected";
    checkbox.dataset.tableIndex = String(index);
    checkbox.checked = true;
    const name = document.createElement("span");
    const title = document.createElement("strong");
    title.textContent = table.name;
    const details = document.createElement("small");
    details.textContent = `${source?.filePath || source?.fileName || "Imported file"} · ${table.rows.length} rows · ${table.columns.length} columns`;
    name.append(title, details);
    label.append(checkbox, name);

    const schemaField = document.createElement("div");
    schemaField.className = "worksheet-schema-field";
    const schemaLabel = document.createElement("label");
    schemaLabel.className = "worksheet-import-field";
    schemaLabel.textContent = "Schema";
    const schemaSelect = document.createElement("select");
    schemaSelect.className = "worksheet-schema-select";
    schemaSelect.dataset.tableIndex = String(index);
    schemaSelect.required = true;
    schemaSelect.setAttribute("aria-label", `Schema for worksheet ${table.name}`);
    schemaLabel.append(schemaSelect);
    const newSchemaField = document.createElement("label");
    newSchemaField.className = "worksheet-new-schema-field hidden";
    newSchemaField.dataset.tableIndex = String(index);
    const newSchemaCaption = document.createElement("span");
    newSchemaCaption.textContent = "New schema";
    const newSchemaInput = document.createElement("input");
    newSchemaInput.type = "text";
    newSchemaInput.className = "worksheet-new-schema";
    newSchemaInput.dataset.tableIndex = String(index);
    newSchemaInput.maxLength = 128;
    newSchemaInput.disabled = true;
    newSchemaInput.setAttribute("aria-label", `New schema for worksheet ${table.name}`);
    newSchemaField.append(newSchemaCaption, newSchemaInput);
    const keyField = document.createElement("label");
    keyField.className = "worksheet-key-field";
    keyField.textContent = "Match keys";
    const keySelect = document.createElement("select");
    keySelect.className = "worksheet-key-columns";
    keySelect.multiple = true;
    keySelect.required = true;
    keySelect.setAttribute("aria-label", `Match key columns for worksheet ${table.name}`);
    populateKeyOptions(keySelect, table);
    keyField.append(keySelect);
    keySelect.addEventListener("change", () => {
      table.matchKeyColumns = selectedKeyColumns(keySelect, table);
    });
    schemaSelect.addEventListener("change", () => {
      syncNewSchemaField(schemaSelect, newSchemaField, newSchemaInput);
    });
    schemaField.append(schemaLabel, newSchemaField);

    const targetField = document.createElement("label");
    targetField.className = "worksheet-import-field";
    const targetCaption = document.createElement("span");
    targetCaption.textContent = "Destination table";
    const targetName = document.createElement("input");
    targetName.type = "text";
    targetName.className = "worksheet-target-name";
    targetName.dataset.tableIndex = String(index);
    const tableBaseName = nameCounts.get(table.name.toLowerCase()) > 1 && source
      ? [
        `S${source.id.replace("source-", "")}`,
        source.fileName.replace(/\.[^.]+$/, ""),
        table.name,
        index + 1
      ].join("_")
      : table.name;
    targetName.value = escapeIdentifier(tableBaseName);
    targetName.maxLength = 128;
    targetName.required = true;
    targetName.setAttribute("aria-label", `Destination table for worksheet ${table.name}`);
    targetField.append(targetCaption, targetName);
    checkbox.addEventListener("change", () => {
      syncWorksheetControls(
        checkbox, schemaSelect, newSchemaField, newSchemaInput, keySelect, targetName
      );
      updateSelectAllWorksheets();
    });
    row.append(label, schemaField, keyField, targetField);
    list.append(row);
    syncWorksheetControls(
      checkbox, schemaSelect, newSchemaField, newSchemaInput, keySelect, targetName
    );
  });
  updateSchemaOptions();
  updateSelectAllWorksheets();
}

function setSaveDialogMode(mode) {
  state.saveMode = mode;
  const bulk = mode === "multiple";
  saveTableDialog.classList.toggle("multiple-import-dialog", bulk);
  const targetTable = byId("target-table");
  byId("save-table-title").textContent = bulk
    ? "Synchronize selected worksheets"
    : "Import rows to the database";
  byId("save-table-description").textContent = bulk
    ? "Each worksheet stays linked to its source file. Choose destinations and unique match columns; new rows are inserted, changed rows updated, and unchanged rows left alone. Nothing is written until you confirm."
    : "Choose a database, schema, table, and unique match columns. New rows are inserted, changed rows updated, and unchanged rows left alone. Missing source-file records are shown for review before any deletion; changes are not applied until you confirm.";
  byId("target-table-field").classList.toggle("hidden", bulk);
  byId("target-schema-field").classList.toggle("hidden", bulk);
  byId("target-new-schema-field").classList.toggle("hidden", bulk);
  byId("target-key-columns-field").classList.toggle("hidden", bulk);
  byId("single-import-fields").classList.toggle("hidden", bulk);
  byId("worksheet-import-options").classList.toggle("hidden", !bulk);
  targetTable.disabled = bulk;
  targetTable.required = !bulk;
  const globalKeySelect = byId("target-key-columns");
  globalKeySelect.disabled = bulk;
  globalKeySelect.required = !bulk;
  syncNewSchemaField(
    byId("target-schema"),
    byId("target-new-schema-field"),
    byId("target-new-schema")
  );
  for (const checkbox of byId("worksheet-import-list").querySelectorAll(".worksheet-import-selected")) {
    const index = checkbox.dataset.tableIndex;
    const schemaSelect = byId("worksheet-import-list")
      .querySelector(`.worksheet-schema-select[data-table-index="${index}"]`);
    const keySelect = byId("worksheet-import-list")
      .querySelector(`.worksheet-key-columns[data-table-index="${index}"]`);
    const targetName = byId("worksheet-import-list")
      .querySelector(`.worksheet-target-name[data-table-index="${index}"]`);
    syncNewSchemaField(
      schemaSelect,
      byId("worksheet-import-list")
        .querySelector(`.worksheet-new-schema-field[data-table-index="${index}"]`),
      byId("worksheet-import-list")
        .querySelector(`.worksheet-new-schema[data-table-index="${index}"]`)
    );
    keySelect.disabled = !bulk || !checkbox.checked;
    keySelect.required = bulk && checkbox.checked;
    targetName.disabled = !bulk || !checkbox.checked;
  }
  byId("confirm-save-table").textContent = bulk
    ? "Review and synchronize worksheets"
    : "Review and synchronize";
  if (bulk) renderWorksheetImportOptions();
}

function selectedImportTargets() {
  if (state.saveMode === "single") {
    const table = activeTable();
    if (!table) return [];
    const schema = byId("target-schema").value === createSchemaValue
      ? byId("target-new-schema").value.trim()
      : byId("target-schema").value;
    const targets = [{
      table,
      schema,
      targetTable: byId("target-table").value.trim(),
      keyColumns: selectedKeyColumns(byId("target-key-columns"), table)
    }];
    validateImportTargets(targets);
    return targets;
  }

  const selected = [...byId("worksheet-import-list").querySelectorAll(".worksheet-import-selected:checked")];
  if (!selected.length) throw new Error("Select at least one worksheet to import.");
  const targets = selected.map((checkbox) => ({
    table: state.tables[Number(checkbox.dataset.tableIndex)],
    schema: (() => {
      const index = checkbox.dataset.tableIndex;
      const schemaSelect = byId("worksheet-import-list")
        .querySelector(`.worksheet-schema-select[data-table-index="${index}"]`);
      return schemaSelect.value === createSchemaValue
        ? byId("worksheet-import-list")
          .querySelector(`.worksheet-new-schema[data-table-index="${index}"]`).value.trim()
        : schemaSelect.value;
    })(),
    targetTable: byId("worksheet-import-list")
      .querySelector(`.worksheet-target-name[data-table-index="${checkbox.dataset.tableIndex}"]`)
      .value.trim(),
    keyColumns: selectedKeyColumns(
      byId("worksheet-import-list")
        .querySelector(`.worksheet-key-columns[data-table-index="${checkbox.dataset.tableIndex}"]`),
      state.tables[Number(checkbox.dataset.tableIndex)]
    )
  }));
  validateImportTargets(targets);
  return targets;
}

function validateImportTargets(targets) {
  const names = new Set();
  for (const target of targets) {
    if (!/^[A-Za-z_][A-Za-z0-9_]{0,127}$/.test(target.schema)) {
      throw new Error(`Use a valid SQL schema name for worksheet "${target.table.name}" (letters, numbers, and underscores only).`);
    }
    if (!/^[A-Za-z_][A-Za-z0-9_]{0,127}$/.test(target.targetTable)) {
      throw new Error(`Use a valid SQL table name for worksheet "${target.table.name}" (letters, numbers, and underscores only).`);
    }
    if (!target.keyColumns.length
        || new Set(target.keyColumns.map((column) => column.toLowerCase())).size !== target.keyColumns.length) {
      throw new Error(`Select one or more unique match columns for worksheet "${target.table.name}".`);
    }
    const normalized = `${target.schema.toLowerCase()}.${target.targetTable.toLowerCase()}`;
    if (names.has(normalized)) {
      throw new Error(`Destination table names must be unique within a schema. "${target.schema}.${target.targetTable}" is listed more than once.`);
    }
    names.add(normalized);
  }
}

async function openSaveDialog(mode = "single") {
  if (!state.canCreate || !state.canUpdate) return;
  const table = activeTable();
  if (!table) return;
  setSaveDialogMode(mode);
  byId("save-table-error").classList.add("hidden");
  if (mode === "single") {
    byId("target-table").value = escapeIdentifier(table.name);
    populateKeyOptions(byId("target-key-columns"), table);
  }
  byId("confirm-save-table").disabled = true;
  try {
    await loadImportTargets();
    if (!state.importTargets.databases.length) {
      throw new Error("No accessible SQL Server databases were found for this connection.");
    }
    updateSchemaOptions();
    saveTableDialog.showModal();
    if (mode === "single") {
      byId("target-table").focus();
      byId("target-table").select();
    }
  } catch (error) {
    if (error.status === 401) {
      window.location.replace("/login.html");
      return;
    }
    byId("save-table-error").textContent = error.message;
    byId("save-table-error").classList.remove("hidden");
    saveTableDialog.showModal();
  } finally {
    byId("confirm-save-table").disabled = false;
  }
}

function syncPayload(target, database, deleteMissing = false, confirmedMissingKeys = []) {
  const { table } = target;
  const databaseOnly = new Set((table.databaseOnlyColumns || []).map((column) => column.toLowerCase()));
  const indexes = table.columns
    .map((column, columnIndex) => ({ column, columnIndex }))
    .filter(({ column }) => !generatedColumnNames.has(column.toLowerCase())
      && !databaseOnly.has(column.toLowerCase()))
    .map(({ columnIndex }) => columnIndex);
  const activeIndex = columnIndex(table, "is_active");
  return {
    database,
    schema: target.schema,
    table: target.targetTable,
    columns: indexes.map((index) => table.columns[index]),
    rows: table.rows.map((row) => indexes.map((index) => row[index] ?? "")),
    keyColumns: target.keyColumns,
    activeStates: table.rows.map((row) => activeIndex < 0
      || !["false", "0", "no"].includes(String(row[activeIndex]).trim().toLowerCase())),
    sourceFileName: table.sourceFileName || "",
    sourceFilePath: table.sourceFilePath || "",
    deleteMissing,
    confirmedMissingKeys
  };
}

function reviewMissingRecords(target, preview) {
  const dialog = byId("sync-review-dialog");
  const head = byId("sync-review-head");
  const body = byId("sync-review-body");
  head.replaceChildren();
  body.replaceChildren();
  const headingRow = document.createElement("tr");
  for (const column of preview.columns) {
    const header = document.createElement("th");
    header.scope = "col";
    header.textContent = column;
    headingRow.append(header);
  }
  head.append(headingRow);
  for (const values of preview.missingRecords) {
    const row = document.createElement("tr");
    for (const value of values) {
      const cell = document.createElement("td");
      cell.textContent = value || "—";
      row.append(cell);
    }
    body.append(row);
  }
  byId("sync-review-title").textContent = `Database-only records · ${target.table.name}`;
  byId("sync-review-summary").textContent =
    `${preview.missingRecords.length} record(s) from ${target.table.sourceFileName || "this file"} are missing from the imported data. `
    + `The synchronization would insert ${preview.rowsToInsert}, update ${preview.rowsToUpdate}, `
    + `and leave ${preview.rowsUnchanged} unchanged. Choose whether to delete these records or keep them in the workbook.`;
  byId("delete-missing-records").classList.toggle("hidden", !state.canDelete);
  byId("delete-missing-records").textContent =
    `Confirm deletion of ${preview.missingRecords.length} records`;

  return new Promise((resolve) => {
    dialog.addEventListener("close", () => resolve(dialog.returnValue || "cancel"), { once: true });
    dialog.returnValue = "";
    dialog.showModal();
  });
}

function appendPreservedRecords(table, preview) {
  const columnMap = preview.columns.map((column) => {
    let index = table.columns.findIndex((existingColumn) => existingColumn.toLowerCase() === column.toLowerCase());
    if (index < 0) {
      index = table.columns.length;
      table.columns.push(column);
      if (!generatedColumnNames.has(column.toLowerCase())) {
        table.databaseOnlyColumns = [...new Set([...(table.databaseOnlyColumns || []), column])];
      }
    }
    return index;
  });
  table.rows = table.rows.map((row) => Array.from(
    { length: table.columns.length },
    (_, index) => row[index] ?? ""
  ));
  for (const missingRecord of preview.missingRecords) {
    const row = Array(table.columns.length).fill("");
    missingRecord.forEach((value, index) => {
      row[columnMap[index]] = value ?? "";
    });
    table.rows.push(row);
  }
  if (state.tables[state.activeTableIndex] === table) renderWorkspace();
}

function confirmedKeyValues(target, preview) {
  const keyIndexes = target.keyColumns.map((key) =>
    preview.columns.findIndex((column) => column.toLowerCase() === key.toLowerCase())
  );
  if (keyIndexes.some((index) => index < 0)) {
    throw new Error("The server preview omitted a selected match-key column.");
  }
  return preview.missingRecords.map((record) => keyIndexes.map((index) => record[index]));
}

async function saveTable(event) {
  event?.preventDefault();
  if (!byId("save-table-form").reportValidity()) return;
  let targets;
  try {
    targets = selectedImportTargets();
  } catch (error) {
    byId("save-table-error").textContent = error.message;
    byId("save-table-error").classList.remove("hidden");
    return;
  }
  if (!targets.length) return;
  const button = byId("confirm-save-table");
  button.disabled = true;
  let slowNoticeTimer;
  byId("save-table-error").classList.add("hidden");
  try {
    const database = byId("target-database").value;
    byId("import-alert").classList.add("hidden");
    slowNoticeTimer = window.setTimeout(() => {
      byId("save-table-error").textContent =
        "Synchronization is still processing. Keep this window open and do not retry; results will appear when the server responds.";
      byId("save-table-error").classList.remove("hidden");
    }, 180_000);

    const plans = [];
    for (let index = 0; index < targets.length; index++) {
      const target = targets[index];
      button.textContent = targets.length === 1
        ? "Comparing database records…"
        : `Comparing worksheet ${index + 1} of ${targets.length}…`;
      showToast(`Comparing ${target.table.name} with ${database}.${target.schema}.${target.targetTable}…`);
      const body = syncPayload(target, database);
      const preview = await apiRequest("/api/database/local-file/preview", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(body)
      });
      if (!preview || !Array.isArray(preview.columns) || !Array.isArray(preview.missingRecords)
          || typeof preview.rowsToInsert !== "number" || typeof preview.rowsToUpdate !== "number"
          || typeof preview.rowsUnchanged !== "number") {
        throw new Error("The server returned an invalid synchronization preview.");
      }
      let deleteMissing = false;
      let confirmedMissingKeys = [];
      if (preview.missingRecords.length) {
        const choice = await reviewMissingRecords(target, preview);
        if (choice === "cancel") return;
        if (choice === "delete") {
          deleteMissing = true;
          confirmedMissingKeys = confirmedKeyValues(target, preview);
        } else {
          plans.push({ target, preview, preserved: true, body });
          continue;
        }
      } else {
        const confirmed = await confirmAction(
          "Confirm data synchronization",
          `${target.table.name}: insert ${preview.rowsToInsert}, update ${preview.rowsToUpdate}, `
            + `leave ${preview.rowsUnchanged} unchanged in ${database}.${target.schema}.${target.targetTable}?`,
          "Synchronize"
        );
        if (!confirmed) return;
      }
      plans.push({
        target,
        preview,
        preserved: false,
        body: { ...body, deleteMissing, confirmedMissingKeys }
      });
    }

    for (const plan of plans) {
      if (plan.preserved) appendPreservedRecords(plan.target.table, plan.preview);
    }

    const outcomes = [];
    for (let index = 0; index < plans.length; index++) {
      const { target, body } = plans[index];
      button.textContent = plans.length === 1
        ? "Synchronizing rows…"
        : `Synchronizing worksheet ${index + 1} of ${plans.length}…`;
      showToast(`Synchronizing ${target.table.name}…`);
      try {
        const result = await apiRequest("/api/database/local-file/save", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(body)
        });
        if (!result || typeof result.rowsInserted !== "number" || !result.database
            || !result.schema || !result.table || !Array.isArray(result.columnsAdded)
            || typeof result.rowsUpdated !== "number" || typeof result.rowsUnchanged !== "number"
            || typeof result.rowsDeleted !== "number") {
          throw new Error("The server returned an unexpected synchronization response. Check the target table before retrying.");
        }
        outcomes.push({
          worksheet: `${target.table.sourceFileName || "File"} · ${target.table.name}`,
          targetTable: target.targetTable,
          result
        });
      } catch (error) {
        if (error.status === 401) {
          window.location.replace("/login.html");
          return;
        }
        if (plans.length === 1) throw error;
        outcomes.push({
          worksheet: `${target.table.sourceFileName || "File"} · ${target.table.name}`,
          targetTable: target.targetTable,
          error: error.message
        });
      }
    }
    saveTableDialog.close();
    showImportResults(outcomes);
    const successfulCount = outcomes.filter((outcome) => outcome.result).length;
    showToast(`${successfulCount} of ${outcomes.length} worksheet${outcomes.length === 1 ? "" : "s"} synchronized`);
  } catch (error) {
    if (error.status === 401) {
      window.location.replace("/login.html");
      return;
    }
    byId("save-table-error").textContent = error.status
      ? error.message
      : `Could not confirm the synchronization result. Check the target table before retrying; the server may still finish. ${error.message}`;
    byId("save-table-error").classList.remove("hidden");
  } finally {
    if (slowNoticeTimer) window.clearTimeout(slowNoticeTimer);
    button.disabled = false;
    button.textContent = state.saveMode === "multiple"
      ? "Review and synchronize worksheets"
      : "Review and synchronize";
  }
}

async function downloadUpdatedWorkbook() {
  const table = activeTable();
  const source = sourceForTable(table);
  if (!source?.file || !isWorkbookFile(source.fileName)) return;
  const button = byId("download-workbook");
  button.disabled = true;
  button.textContent = "Preparing workbook…";
  try {
    const formData = new FormData();
    formData.append("file", source.file, source.fileName);
    const workbookTables = state.tables
      .filter((workbookTable) => workbookTable.sourceId === source.id)
      .map(({ name, columns, rows }) => ({ name, columns, rows }));
    formData.append(
      "tables",
      new Blob([JSON.stringify({ tables: workbookTables })], { type: "application/json" })
    );
    const response = await fetch("/api/database/local-file/workbook", {
      method: "POST",
      headers: { "X-XSRF-TOKEN": await csrfToken() },
      body: formData,
      credentials: "same-origin"
    });
    if (!response.ok) {
      if (response.status === 401) {
        window.location.replace("/login.html");
        return;
      }
      const body = await response.json().catch(() => null);
      throw new Error(body?.detail || body?.message || body?.error || `Could not create workbook (${response.status})`);
    }
    const workbookBlob = await response.blob();
    const url = URL.createObjectURL(workbookBlob);
    const link = document.createElement("a");
    link.href = url;
    link.download = source.fileName.replace(/(\.[^.]+)?$/, "-updated$1");
    document.body.append(link);
    link.click();
    link.remove();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    showToast(`Downloaded an updated copy of ${source.fileName}.`);
  } catch (error) {
    showToast(error.message);
  } finally {
    button.disabled = false;
    button.textContent = state.files.length > 1
      ? `Download ${source.fileName}`
      : "Download updated Excel";
  }
}

async function initialize() {
  try {
    const user = await apiRequest("/api/auth/me");
    state.currentUser = user.username;
    const permissions = new Set(user.permissions);
    state.canRead = permissions.has("database:read");
    state.canCreate = permissions.has("database:create");
    state.canUpdate = permissions.has("database:update");
    state.canDelete = permissions.has("database:delete");
    renderPendingFiles();
    if (!state.canRead) showAlert("Your account does not have permission to open data files.");
  } catch (error) {
    if (error.status === 401) {
      window.location.replace("/login.html");
      return;
    }
    showAlert(`Could not load your account: ${error.message}`);
  }
}

byId("local-file").addEventListener("change", (event) => {
  addPendingFiles([...event.currentTarget.files]);
  event.currentTarget.value = "";
});
byId("local-folder").addEventListener("change", (event) => {
  addPendingFiles([...event.currentTarget.files]);
  event.currentTarget.value = "";
});
byId("choose-folder").addEventListener("click", () => byId("local-folder").click());
byId("select-all-files").addEventListener("change", (event) => {
  const selected = event.currentTarget.checked;
  for (const entry of state.pendingFiles) {
    if (!isLoadedFile(entry.file)) entry.selected = selected;
  }
  renderPendingFiles();
});
byId("clear-file-selection").addEventListener("click", () => {
  state.pendingFiles = [];
  byId("local-file").value = "";
  byId("local-folder").value = "";
  byId("file-selection-note").classList.add("hidden");
  renderPendingFiles();
});
byId("delimiter").addEventListener("change", () => {
  byId("custom-delimiter-control").classList.toggle("hidden", byId("delimiter").value !== "custom");
});
byId("open-file").addEventListener("click", openFile);
byId("file-search").addEventListener("input", () => {
  state.page = 0;
  renderTableRows();
});
byId("add-file-row").addEventListener("click", () => openRowDialog());
byId("file-row-form").addEventListener("submit", saveRow);
byId("save-to-database").addEventListener("click", () => openSaveDialog("single"));
byId("save-worksheets").addEventListener("click", () => openSaveDialog("multiple"));
byId("save-table-form").addEventListener("submit", saveTable);
byId("confirm-save-table").addEventListener("click", () => saveTable());
byId("download-workbook").addEventListener("click", downloadUpdatedWorkbook);
byId("keep-missing-records").addEventListener("click", () => {
  const dialog = byId("sync-review-dialog");
  dialog.returnValue = "keep";
  dialog.close();
});
byId("delete-missing-records").addEventListener("click", () => {
  const dialog = byId("sync-review-dialog");
  dialog.returnValue = "delete";
  dialog.close();
});
for (const cancelButton of document.querySelectorAll("[data-sync-review-cancel]")) {
  cancelButton.addEventListener("click", () => {
    const dialog = byId("sync-review-dialog");
    dialog.returnValue = "cancel";
    dialog.close();
  });
}
byId("target-schema").addEventListener("change", () => {
  syncNewSchemaField(
    byId("target-schema"),
    byId("target-new-schema-field"),
    byId("target-new-schema")
  );
});
byId("target-database").addEventListener("change", updateSchemaOptions);
byId("target-key-columns").addEventListener("change", () => {
  const table = activeTable();
  if (table) {
    table.matchKeyColumns = selectedKeyColumns(byId("target-key-columns"), table);
  }
});
byId("select-all-worksheets").addEventListener("change", (event) => {
  const selected = event.currentTarget.checked;
  for (const checkbox of byId("worksheet-import-list").querySelectorAll(".worksheet-import-selected")) {
    checkbox.checked = selected;
    const index = checkbox.dataset.tableIndex;
    const schemaSelect = byId("worksheet-import-list")
      .querySelector(`.worksheet-schema-select[data-table-index="${index}"]`);
    const newSchemaField = byId("worksheet-import-list")
      .querySelector(`.worksheet-new-schema-field[data-table-index="${index}"]`);
    const newSchemaInput = byId("worksheet-import-list")
      .querySelector(`.worksheet-new-schema[data-table-index="${index}"]`);
    const keySelect = byId("worksheet-import-list")
      .querySelector(`.worksheet-key-columns[data-table-index="${index}"]`);
    const targetName = byId("worksheet-import-list")
      .querySelector(`.worksheet-target-name[data-table-index="${index}"]`);
    syncWorksheetControls(
      checkbox,
      schemaSelect,
      newSchemaField,
      newSchemaInput,
      keySelect,
      targetName
    );
  }
  updateSelectAllWorksheets();
});
byId("file-previous-page").addEventListener("click", () => {
  if (state.page > 0) {
    state.page--;
    renderTableRows();
  }
});
byId("file-next-page").addEventListener("click", () => {
  state.page++;
  renderTableRows();
});
for (const button of document.querySelectorAll("[data-file-dialog-close]")) {
  button.addEventListener("click", () => rowDialog.close());
}
for (const button of document.querySelectorAll("[data-save-dialog-close]")) {
  button.addEventListener("click", () => saveTableDialog.close());
}
for (const button of document.querySelectorAll("[data-workspace-return]")) {
  button.addEventListener("click", (event) => {
    event.preventDefault();
    window.location.replace(`/?refresh=${Date.now()}`);
  });
}
for (const dialog of [rowDialog, saveTableDialog]) {
  dialog.addEventListener("click", (event) => {
    if (event.target === dialog) dialog.close();
  });
}
initialize();

const state = {
  tables: [],
  table: null,
  page: 0,
  size: 100,
  total: 0,
  records: [],
  mode: "create",
  editingRecord: null,
  showAllTables: false,
  renameTarget: null,
  preferences: {
    groupLabels: {},
    tableLabels: {},
    hiddenGroups: [],
    hiddenTables: [],
    expandedSchemas: []
  },
  toastTimer: null
};

const organizationStorageKey = "bkg-explorer-organization";

const defaults = {
  accent: "#6457dc",
  background: "#f5f7fb",
  surface: "#ffffff",
  density: "comfortable",
  imageUrl: "",
  logoUrl: ""
};

const byId = (id) => document.getElementById(id);
const overviewView = byId("overview-view");
const tableView = byId("table-view");
const configurationView = byId("configuration-view");
const recordDialog = byId("record-dialog");
const designerDialog = byId("designer-dialog");

function safeText(value) {
  if (value === null || value === undefined || value === "") return "—";
  if (typeof value === "object") return JSON.stringify(value);
  return String(value);
}

function escapeHtml(value) {
  return String(value).replace(/[&<>"']/g, (character) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;"
  })[character]);
}

function showToast(message) {
  const toast = byId("toast");
  toast.textContent = message;
  toast.classList.add("visible");
  window.clearTimeout(state.toastTimer);
  state.toastTimer = window.setTimeout(() => toast.classList.remove("visible"), 3000);
}

async function request(path, options = {}) {
  const response = await fetch(path, {
    ...options,
    headers: { "Content-Type": "application/json", ...options.headers }
  });
  if (!response.ok) {
    let message = `Request failed (${response.status})`;
    if ((response.headers.get("content-type") || "").includes("json")) {
      const body = await response.json().catch(() => null);
      message = body?.detail || body?.message || body?.error || message;
    } else {
      const text = await response.text().catch(() => "");
      if (text && !/<(?:!doctype|html)\b/i.test(text)) message = text;
    }
    throw new Error(message);
  }
  if (response.status === 204 || response.status === 201) return null;
  return response.json();
}

function tableLabel(table) {
  return state.preferences.tableLabels[table.id]
    || table.name.replace(/([a-z0-9])([A-Z])/g, "$1 $2").replace(/[_-]+/g, " ");
}

function schemaGroupKey(table) {
  return table.schema ? `schema:${table.schema}` : "schema:default";
}

function schemaGroupLabel(table) {
  return state.preferences.groupLabels[schemaGroupKey(table)] || table.schema || "Default schema";
}

function visibleTables() {
  return state.tables.filter((table) =>
    !state.preferences.hiddenGroups.includes(schemaGroupKey(table))
    && !state.preferences.hiddenTables.includes(table.id));
}

function loadExplorerPreferences() {
  try {
    const saved = JSON.parse(localStorage.getItem(organizationStorageKey) || "{}");
    return {
      groupLabels: saved.groupLabels && typeof saved.groupLabels === "object" ? saved.groupLabels : {},
      tableLabels: saved.tableLabels && typeof saved.tableLabels === "object" ? saved.tableLabels : {},
      hiddenGroups: Array.isArray(saved.hiddenGroups) ? saved.hiddenGroups : [],
      hiddenTables: Array.isArray(saved.hiddenTables) ? saved.hiddenTables : [],
      expandedSchemas: Array.isArray(saved.expandedSchemas) ? saved.expandedSchemas : []
    };
  } catch {
    return { groupLabels: {}, tableLabels: {}, hiddenGroups: [], hiddenTables: [], expandedSchemas: [] };
  }
}

function saveExplorerPreferences() {
  localStorage.setItem(organizationStorageKey, JSON.stringify(state.preferences));
}

function makeActionMenu(label, actions) {
  const menu = document.createElement("details");
  menu.className = "nav-action-menu";
  const trigger = document.createElement("summary");
  trigger.setAttribute("aria-label", `${label} actions`);
  trigger.title = `${label} actions`;
  trigger.textContent = "•••";
  const list = document.createElement("div");
  list.className = "nav-action-list";
  for (const action of actions) {
    const button = document.createElement("button");
    button.type = "button";
    button.textContent = action.label;
    if (action.danger) button.classList.add("danger");
    button.addEventListener("click", (event) => {
      event.stopPropagation();
      menu.open = false;
      action.run();
    });
    list.append(button);
  }
  menu.append(trigger, list);
  return menu;
}

function setActiveNavigation(tableId) {
  document.querySelectorAll(".table-nav-link").forEach((button) => {
    button.classList.toggle("active", button.dataset.tableId === tableId);
  });
  byId("nav-overview").classList.toggle("active", !tableId);
}

function renderNavigation() {
  byId("table-count").textContent = String(visibleTables().length);
  const navigation = byId("table-navigation");
  navigation.replaceChildren();
  if (!state.tables.length) {
    const empty = document.createElement("p");
    empty.className = "nav-empty";
    empty.textContent = "Tables appear here when enabled.";
    navigation.append(empty);
    return;
  }
  const groups = new Map();
  for (const table of state.tables) {
    const key = schemaGroupKey(table);
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key).push(table);
  }

  const shownGroups = [...groups.entries()].filter(([key]) =>
    !state.preferences.hiddenGroups.includes(key));
  if (!shownGroups.length) {
    const empty = document.createElement("p");
    empty.className = "nav-empty";
    empty.textContent = "All schema groups are hidden.";
    navigation.append(empty);
  }

  for (const [key, tables] of shownGroups) {
    const group = document.createElement("section");
    group.className = "schema-group";
    const header = document.createElement("div");
    header.className = "schema-group-header";
    const expanded = state.preferences.expandedSchemas.includes(key);
    const toggle = document.createElement("button");
    toggle.type = "button";
    toggle.className = "schema-toggle";
    toggle.setAttribute("aria-expanded", String(expanded));
    const chevron = document.createElement("span");
    chevron.className = "schema-chevron";
    chevron.textContent = expanded ? "⌄" : "›";
    const icon = document.createElement("span");
    icon.className = "schema-icon";
    icon.setAttribute("aria-hidden", "true");
    icon.textContent = "▱";
    const name = document.createElement("span");
    name.className = "schema-name";
    name.textContent = schemaGroupLabel(tables[0]);
    const count = document.createElement("span");
    count.className = "schema-count";
    count.textContent = String(tables.filter((table) =>
      !state.preferences.hiddenTables.includes(table.id)).length);
    toggle.append(chevron, icon, name, count);
    toggle.addEventListener("click", () => {
      const expandedGroups = state.preferences.expandedSchemas;
      state.preferences.expandedSchemas = expanded
        ? expandedGroups.filter((groupId) => groupId !== key)
        : [...expandedGroups, key];
      saveExplorerPreferences();
      renderNavigation();
    });

    const actions = makeActionMenu(schemaGroupLabel(tables[0]), [
      { label: "Rename group in explorer", run: () => openRenameDialog("group", key, schemaGroupLabel(tables[0])) },
      { label: "Remove group from explorer", danger: true, run: () => hideGroup(key, schemaGroupLabel(tables[0])) }
    ]);
    header.append(toggle, actions);
    group.append(header);

    const contents = document.createElement("div");
    contents.className = "schema-group-tables";
    contents.classList.toggle("hidden", !expanded);
    const groupTables = tables.filter((table) => !state.preferences.hiddenTables.includes(table.id));
    if (!groupTables.length) {
      const empty = document.createElement("p");
      empty.className = "nav-empty group-empty";
      empty.textContent = "All tables in this group are hidden.";
      contents.append(empty);
    }
    for (const table of groupTables) {
      const entry = document.createElement("div");
      entry.className = "table-nav-entry";
      const button = document.createElement("button");
      button.type = "button";
      button.className = "table-nav-link";
      button.dataset.tableId = table.id;
      const tableIcon = document.createElement("span");
      tableIcon.className = "table-nav-icon";
      tableIcon.setAttribute("aria-hidden", "true");
      tableIcon.textContent = "▤";
      const label = document.createElement("span");
      label.className = "table-nav-label";
      label.textContent = tableLabel(table);
      button.append(tableIcon, label);
      button.addEventListener("click", () => openTable(table));
      const tableActions = makeActionMenu(tableLabel(table), [
        { label: "Rename in explorer", run: () => openRenameDialog("table", table.id, tableLabel(table)) },
        { label: "Remove from explorer", danger: true, run: () => hideTable(table) }
      ]);
      entry.append(button, tableActions);
      contents.append(entry);
    }
    group.append(contents);
    navigation.append(group);
  }
  setActiveNavigation(state.table?.id || null);
}

function hideGroup(key, label) {
  if (!window.confirm(`Remove "${label}" from this explorer? This only hides the group; its schema, tables, and data will not be changed.`)) return;
  state.preferences.hiddenGroups = [...state.preferences.hiddenGroups, key];
  saveExplorerPreferences();
  renderNavigation();
  renderTableCards();
  if (state.table && schemaGroupKey(state.table) === key) showOverview();
  showToast("Schema group removed from this explorer");
}

function hideTable(table) {
  if (!window.confirm(`Remove "${tableLabel(table)}" from this explorer? The database table and its data will not be changed.`)) return;
  state.preferences.hiddenTables = [...state.preferences.hiddenTables, table.id];
  saveExplorerPreferences();
  renderNavigation();
  renderTableCards();
  if (state.table?.id === table.id) showOverview();
  showToast("Table removed from this explorer");
}

function openRenameDialog(type, key, currentName) {
  state.renameTarget = { type, key };
  byId("rename-title").textContent = type === "group" ? "Rename schema group" : "Rename table label";
  byId("rename-description").textContent = type === "group"
    ? "This changes the group label in this explorer only."
    : "This changes the table label in this explorer only. The database table name is unchanged.";
  byId("rename-value").value = currentName;
  byId("rename-error").classList.add("hidden");
  byId("rename-dialog").showModal();
  byId("rename-value").focus();
  byId("rename-value").select();
}

function updateActiveTableLabels() {
  if (!state.table) return;
  const label = tableLabel(state.table);
  byId("table-title").textContent = label;
  byId("breadcrumb-current").textContent = label;
  byId("summary-table-name").textContent = label;
  byId("schema-label").textContent = schemaGroupLabel(state.table);
}

function saveRename(event) {
  event.preventDefault();
  const value = byId("rename-value").value.trim();
  if (!value) {
    byId("rename-error").textContent = "Enter a display name.";
    byId("rename-error").classList.remove("hidden");
    return;
  }
  if (state.renameTarget.type === "group") {
    state.preferences.groupLabels[state.renameTarget.key] = value;
  } else {
    state.preferences.tableLabels[state.renameTarget.key] = value;
  }
  saveExplorerPreferences();
  byId("rename-dialog").close();
  renderNavigation();
  renderTableCards();
  updateActiveTableLabels();
  showToast("Explorer label updated");
}

function restoreHiddenItem(type, key) {
  if (type === "group") {
    state.preferences.hiddenGroups = state.preferences.hiddenGroups.filter((groupId) => groupId !== key);
  } else {
    state.preferences.hiddenTables = state.preferences.hiddenTables.filter((tableId) => tableId !== key);
    const table = state.tables.find((candidate) => candidate.id === key);
    if (table) {
      const groupKey = schemaGroupKey(table);
      state.preferences.hiddenGroups = state.preferences.hiddenGroups.filter((groupId) => groupId !== groupKey);
    }
  }
  saveExplorerPreferences();
  renderNavigation();
  renderTableCards();
  renderHiddenItems();
  showToast(type === "group" ? "Schema group restored" : "Table restored");
}

function renderHiddenItems() {
  const list = byId("hidden-items-list");
  list.replaceChildren();
  const hiddenGroups = state.preferences.hiddenGroups;
  const hiddenTables = state.preferences.hiddenTables;
  if (!hiddenGroups.length && !hiddenTables.length) {
    const empty = document.createElement("p");
    empty.className = "hidden-items-empty";
    empty.textContent = "There are no hidden groups or tables.";
    list.append(empty);
    return;
  }
  for (const groupKey of hiddenGroups) {
    const table = state.tables.find((candidate) => schemaGroupKey(candidate) === groupKey);
    const label = table ? schemaGroupLabel(table) : state.preferences.groupLabels[groupKey] || groupKey;
    list.append(makeRestoreRow("Schema group", label, () => restoreHiddenItem("group", groupKey)));
  }
  for (const tableId of hiddenTables) {
    const table = state.tables.find((candidate) => candidate.id === tableId);
    const label = table ? `${tableLabel(table)} · ${schemaGroupLabel(table)}` : tableId;
    list.append(makeRestoreRow("Table", label, () => restoreHiddenItem("table", tableId)));
  }
}

function makeRestoreRow(kind, label, restore) {
  const row = document.createElement("div");
  row.className = "hidden-item-row";
  const copy = document.createElement("div");
  copy.className = "hidden-item-copy";
  const type = document.createElement("small");
  type.textContent = kind;
  const name = document.createElement("strong");
  name.textContent = label;
  copy.append(type, name);
  const button = document.createElement("button");
  button.type = "button";
  button.className = "button button-outline";
  button.textContent = "Restore";
  button.addEventListener("click", restore);
  row.append(copy, button);
  return row;
}

function openHiddenItems() {
  renderHiddenItems();
  byId("hidden-items-dialog").showModal();
}

function renderTableCards() {
  const container = byId("table-cards");
  container.replaceChildren();
  if (!state.tables.length) {
    const empty = document.createElement("div");
    empty.className = "empty-card";
    empty.innerHTML = '<span class="empty-icon">▤</span><strong>No tables enabled yet</strong><p>Configure CRUD_ALLOWED_TABLES to choose which database tables are available in this workspace.</p>';
    container.append(empty);
    return;
  }
  const availableTables = visibleTables();
  if (!availableTables.length) {
    const empty = document.createElement("div");
    empty.className = "empty-card";
    empty.innerHTML = '<span class="empty-icon">◉</span><strong>All tables are hidden in this explorer</strong><p>Your database objects and records are unchanged. Restore items to show them here again.</p>';
    const restore = document.createElement("button");
    restore.type = "button";
    restore.className = "text-button";
    restore.textContent = "Manage hidden items →";
    restore.addEventListener("click", openHiddenItems);
    empty.append(restore);
    container.append(empty);
    byId("view-all-tables").classList.add("hidden");
    return;
  }
  for (const table of availableTables.slice(0, state.showAllTables ? availableTables.length : 6)) {
    const card = document.createElement("button");
    card.type = "button";
    card.className = "table-card";
    card.innerHTML = `<div class="table-card-top"><span class="table-card-icon">▤</span><span class="table-card-arrow" aria-hidden="true">↗</span></div><h3>${escapeHtml(tableLabel(table))}</h3><p>${table.columns.length} fields · ${table.writable ? "Editable" : "Read only"}</p>`;
    card.addEventListener("click", () => openTable(table));
    container.append(card);
  }
  byId("view-all-tables").classList.toggle("hidden", availableTables.length <= 6);
  byId("view-all-tables").textContent = state.showAllTables ? "Show fewer ↑" : "View all →";
}

function showOverview() {
  state.table = null;
  overviewView.classList.remove("hidden");
  tableView.classList.add("hidden");
  configurationView.classList.add("hidden");
  byId("breadcrumb-current").textContent = "Overview";
  byId("stat-tables").textContent = String(visibleTables().length);
  byId("stat-records").textContent = "—";
  byId("stat-status").textContent = "Connected";
  byId("stat-status").classList.add("status-online");
  setActiveNavigation(null);
}

async function loadTables() {
  try {
    state.tables = await request("/api/database/tables");
    byId("connection-label").textContent = "Connected";
    document.querySelector(".connection-dot").classList.add("online");
    renderNavigation();
    renderTableCards();
    if (state.tables.length === 0) {
      overviewView.classList.add("hidden");
      tableView.classList.add("hidden");
      configurationView.classList.remove("hidden");
      byId("stat-tables").textContent = "0";
      byId("stat-status").textContent = "Connected";
      byId("stat-status").classList.add("status-online");
      byId("connection-label").textContent = "No tables enabled";
      return;
    }
    showOverview();
  } catch (error) {
    byId("connection-label").textContent = "Connection unavailable";
    document.querySelector(".connection-dot").classList.remove("online");
    byId("stat-status").textContent = "Offline";
    byId("stat-tables").textContent = "—";
    byId("stat-records").textContent = "—";
    overviewView.classList.add("hidden");
    tableView.classList.add("hidden");
    configurationView.classList.remove("hidden");
    showToast(error.message);
  }
}

function openTable(table) {
  state.table = table;
  state.page = 0;
  state.records = [];
  overviewView.classList.add("hidden");
  configurationView.classList.add("hidden");
  tableView.classList.remove("hidden");
  const label = tableLabel(table);
  byId("table-title").textContent = label;
  byId("breadcrumb-current").textContent = label;
  byId("summary-table-name").textContent = label;
  byId("schema-label").textContent = table.schema || "Default schema";
  byId("writable-label").textContent = table.writable ? "Editable" : "Read only";
  byId("writable-label").classList.toggle("readonly", !table.writable);
  byId("create-record").classList.toggle("hidden", !table.writable);
  byId("record-search").value = "";
  setActiveNavigation(table.id);
  loadRecords();
}

async function loadRecords() {
  if (!state.table) return;
  const params = new URLSearchParams({
    table: state.table.id,
    page: String(state.page),
    size: String(state.size)
  });
  byId("table-alert").classList.add("hidden");
  byId("record-body").replaceChildren();
  byId("record-head").replaceChildren();
  try {
    const result = await request(`/api/database/records?${params}`);
    state.records = result.records;
    state.total = result.totalElements;
    renderRecords();
  } catch (error) {
    const alert = byId("table-alert");
    alert.textContent = error.message;
    alert.classList.remove("hidden");
    byId("table-empty").classList.add("hidden");
  }
}

function valueFor(record, name) {
  const key = Object.keys(record).find((candidate) => candidate.toLowerCase() === name.toLowerCase());
  return key === undefined ? undefined : record[key];
}

function renderRecords() {
  const table = state.table;
  const search = byId("record-search").value.trim().toLowerCase();
  const visibleRecords = state.records.filter((record) => !search
    || Object.values(record).some((value) => safeText(value).toLowerCase().includes(search)));
  const columns = table.columns.slice(0, 6);
  const headRow = document.createElement("tr");
  for (const column of columns) {
    const heading = document.createElement("th");
    heading.textContent = column.name;
    headRow.append(heading);
  }
  if (table.writable) {
    const actions = document.createElement("th");
    actions.textContent = "ACTIONS";
    headRow.append(actions);
  }
  byId("record-head").append(headRow);

  const body = byId("record-body");
  body.replaceChildren();
  for (const record of visibleRecords) {
    const row = document.createElement("tr");
    for (const column of columns) {
      const cell = document.createElement("td");
      const value = safeText(valueFor(record, column.name));
      cell.textContent = value;
      cell.title = value;
      row.append(cell);
    }
    if (table.writable) {
      const actionsCell = document.createElement("td");
      const actions = document.createElement("div");
      actions.className = "row-actions";
      const edit = document.createElement("button");
      edit.type = "button";
      edit.className = "row-action";
      edit.textContent = "Edit";
      edit.addEventListener("click", () => openRecordDialog("edit", record));
      const remove = document.createElement("button");
      remove.type = "button";
      remove.className = "row-action delete";
      remove.textContent = "Delete";
      remove.addEventListener("click", () => deleteRecord(record));
      actions.append(edit, remove);
      actionsCell.append(actions);
      row.append(actionsCell);
    }
    body.append(row);
  }
  byId("table-empty").classList.toggle("hidden", visibleRecords.length > 0);
  byId("table-scroll").classList.toggle("hidden", visibleRecords.length === 0);
  const start = state.total === 0 ? 0 : state.page * state.size + 1;
  const end = Math.min((state.page + 1) * state.size, state.total);
  byId("summary-table-meta").textContent = `${state.total.toLocaleString()} records · ${table.columns.length} fields`;
  byId("records-subtitle").textContent = `${state.total.toLocaleString()} records in ${tableLabel(table)}.`;
  byId("page-status").textContent = `Showing ${start}–${end} of ${state.total.toLocaleString()} records`;
  byId("page-number").textContent = `Page ${state.page + 1}`;
  byId("previous-page").disabled = state.page === 0;
  byId("next-page").disabled = (state.page + 1) * state.size >= state.total;
  byId("stat-records").textContent = state.total.toLocaleString();
}

function fieldInput(column, value, mode) {
  const label = document.createElement("label");
  label.className = "field-control";
  const title = document.createElement("span");
  title.textContent = column.name;
  if (column.primaryKey && !column.generated) {
    const requiredNote = document.createElement("small");
    requiredNote.textContent = " · key";
    title.append(requiredNote);
  }
  label.append(title);
  const typeName = column.type.toLowerCase();
  let input;
  if (/^(bit|boolean)$/.test(typeName)) {
    input = document.createElement("input");
    input.type = "checkbox";
    input.checked = value === true || value === 1 || value === "1";
    input.dataset.fieldName = column.name;
    label.append(input);
    appendNullToggle(label, input, column);
    return label;
  }
  input = document.createElement("input");
  if (/date/.test(typeName) && /time|timestamp|datetime/.test(typeName)) {
    input.type = "datetime-local";
    input.value = value ? String(value).slice(0, 16).replace(" ", "T") : "";
  } else if (/date/.test(typeName)) {
    input.type = "date";
    input.value = value ? String(value).slice(0, 10) : "";
  } else if (/int|numeric|decimal|money|float|real|double/.test(typeName)) {
    input.type = "number";
    if (/decimal|numeric|money|float|real|double/.test(typeName)) input.step = "any";
  } else {
    input.type = "text";
    if (/binary|blob|image/.test(typeName)) input.placeholder = "Base64 encoded binary";
  }
  input.value = value === null || value === undefined ? "" : String(value);
  input.dataset.fieldName = column.name;
  input.required = !column.nullable && !column.hasDefault && !column.generated;
  input.disabled = mode === "edit" && column.primaryKey;
  label.append(input);
  appendNullToggle(label, input, column);
  if (input.disabled) label.classList.add("full-width");
  return label;
}

function appendNullToggle(label, input, column) {
  if (!column.nullable) return;
  const toggleLabel = document.createElement("span");
  toggleLabel.className = "null-toggle";
  const toggle = document.createElement("input");
  toggle.type = "checkbox";
  toggle.dataset.nullFor = column.name;
  toggle.setAttribute("aria-label", `Set ${column.name} to null`);
  toggle.addEventListener("change", () => { input.disabled = toggle.checked; });
  toggleLabel.append(toggle, document.createTextNode(" Set to NULL"));
  label.append(toggleLabel);
}

function openRecordDialog(mode, record = null) {
  state.mode = mode;
  state.editingRecord = record;
  const isEdit = mode === "edit";
  byId("record-dialog-title").textContent = isEdit ? "Edit record" : "Add record";
  byId("record-dialog-description").textContent = isEdit
    ? "Update the fields you'd like to change."
    : `Create a new record in ${tableLabel(state.table)}.`;
  byId("save-record").textContent = isEdit ? "Save changes" : "Create record";
  byId("form-error").classList.add("hidden");
  const fields = byId("record-fields");
  fields.replaceChildren();
  for (const column of state.table.columns) {
    if (column.generated || (isEdit && column.primaryKey)) continue;
    fields.append(fieldInput(column, isEdit ? valueFor(record, column.name) : null, mode));
  }
  if (isEdit && state.table.primaryKeys.length) {
    const keyDisplay = document.createElement("div");
    keyDisplay.className = "key-value full-width";
    keyDisplay.textContent = `Record key · ${state.table.primaryKeys.map((key) => `${key}: ${safeText(valueFor(record, key))}`).join(" · ")}`;
    fields.append(keyDisplay);
  }
  recordDialog.showModal();
}

function collectFormValues() {
  const values = {};
  byId("record-fields").querySelectorAll("[data-field-name]").forEach((input) => {
    const name = input.dataset.fieldName;
    const nullToggle = byId("record-fields").querySelector(`[data-null-for="${CSS.escape(name)}"]`);
    if (nullToggle?.checked) {
      values[name] = null;
      return;
    }
    if (input.disabled) return;
    const value = input.type === "checkbox" ? input.checked : input.value;
    if (input.type === "number" && value === "") return;
    values[name] = value;
  });
  return values;
}

function recordKey(record) {
  const key = {};
  for (const name of state.table.primaryKeys) key[name] = valueFor(record, name);
  return key;
}

async function saveRecord(event) {
  event.preventDefault();
  const values = collectFormValues();
  const params = new URLSearchParams({ table: state.table.id });
  const isEdit = state.mode === "edit";
  try {
    if (isEdit) {
      await request(`/api/database/records?${params}`, {
        method: "PUT",
        body: JSON.stringify({ key: recordKey(state.editingRecord), values })
      });
    } else {
      await request(`/api/database/records?${params}`, { method: "POST", body: JSON.stringify(values) });
    }
    recordDialog.close();
    showToast(isEdit ? "Record updated successfully" : "Record created successfully");
    await loadRecords();
  } catch (error) {
    byId("form-error").textContent = error.message;
    byId("form-error").classList.remove("hidden");
  }
}

async function deleteRecord(record) {
  const key = recordKey(record);
  if (!window.confirm(`Delete this record from ${tableLabel(state.table)}? This cannot be undone.`)) return;
  const params = new URLSearchParams({ table: state.table.id });
  try {
    await request(`/api/database/records?${params}`, {
      method: "DELETE",
      body: JSON.stringify({ key })
    });
    if (state.records.length === 1 && state.page > 0) state.page--;
    showToast("Record deleted successfully");
    await loadRecords();
  } catch (error) {
    showToast(error.message);
  }
}

function validImageUrl(value) {
  if (!value) return "";
  try {
    const url = new URL(value);
    return url.protocol === "https:" ? url.href : "";
  } catch {
    return "";
  }
}

function applyAppearance(settings) {
  const root = document.documentElement;
  root.style.setProperty("--accent", settings.accent);
  root.style.setProperty("--accent-strong", adjustColor(settings.accent, -12));
  root.style.setProperty("--accent-soft", `${settings.accent}18`);
  root.style.setProperty("--page", settings.background);
  root.style.setProperty("--surface", settings.surface);
  document.body.classList.toggle("density-compact", settings.density === "compact");
  const image = validImageUrl(settings.imageUrl);
  root.style.setProperty("--workspace-image", image
    ? `url("${image.replace(/["\\]/g, "")}")`
    : 'url("/images/workspace-cover.svg")');
  const logo = validImageUrl(settings.logoUrl);
  byId("brand-logo").src = logo;
  byId("brand-mark").classList.toggle("has-logo", Boolean(logo));
  syncAppearanceForm(settings);
}

function adjustColor(hex, amount) {
  const value = Number.parseInt(hex.slice(1), 16);
  const red = Math.max(0, Math.min(255, (value >> 16) + amount));
  const green = Math.max(0, Math.min(255, ((value >> 8) & 255) + amount));
  const blue = Math.max(0, Math.min(255, (value & 255) + amount));
  return `#${((1 << 24) + (red << 16) + (green << 8) + blue).toString(16).slice(1)}`;
}

function syncAppearanceForm(settings) {
  byId("accent-color").value = settings.accent;
  byId("background-color").value = settings.background;
  byId("surface-color").value = settings.surface;
  byId("density-select").value = settings.density;
  byId("image-url").value = settings.imageUrl || "";
  byId("logo-url").value = settings.logoUrl || "";
}

function currentAppearance() {
  return {
    accent: byId("accent-color").value,
    background: byId("background-color").value,
    surface: byId("surface-color").value,
    density: byId("density-select").value,
    imageUrl: validImageUrl(byId("image-url").value.trim()),
    logoUrl: validImageUrl(byId("logo-url").value.trim())
  };
}

function openDesigner() {
  designerDialog.showModal();
}

function setupEvents() {
  byId("nav-overview").addEventListener("click", showOverview);
  [byId("open-designer"), byId("top-customize"), byId("overview-designer")].forEach((button) => button.addEventListener("click", openDesigner));
  byId("browse-tables").addEventListener("click", () => {
    const firstTable = visibleTables()[0];
    if (firstTable) openTable(firstTable);
    else showToast("Enable tables with CRUD_ALLOWED_TABLES to get started");
  });
  byId("view-all-tables").addEventListener("click", () => {
    state.showAllTables = !state.showAllTables;
    renderTableCards();
  });
  byId("create-record").addEventListener("click", () => openRecordDialog("create"));
  byId("record-form").addEventListener("submit", saveRecord);
  byId("record-search").addEventListener("input", renderRecords);
  byId("refresh-records").addEventListener("click", loadRecords);
  byId("previous-page").addEventListener("click", () => {
    if (state.page > 0) { state.page--; loadRecords(); }
  });
  byId("next-page").addEventListener("click", () => {
    if ((state.page + 1) * state.size < state.total) { state.page++; loadRecords(); }
  });
  byId("retry-connection").addEventListener("click", loadTables);
  byId("manage-hidden-open").addEventListener("click", openHiddenItems);
  byId("rename-form").addEventListener("submit", saveRename);
  byId("designer-form").addEventListener("submit", (event) => {
    event.preventDefault();
    const imageInput = byId("image-url").value.trim();
    const logoInput = byId("logo-url").value.trim();
    const error = byId("designer-error");
    if ((imageInput && !validImageUrl(imageInput)) || (logoInput && !validImageUrl(logoInput))) {
      error.textContent = "Background and logo images must use valid HTTPS URLs.";
      error.classList.remove("hidden");
      return;
    }
    error.classList.add("hidden");
    const settings = currentAppearance();
    applyAppearance(settings);
    localStorage.setItem("bkg-workspace-appearance", JSON.stringify(settings));
    designerDialog.close();
    showToast("Workspace appearance saved");
  });
  byId("reset-style").addEventListener("click", () => {
    localStorage.removeItem("bkg-workspace-appearance");
    applyAppearance(defaults);
    showToast("Appearance reset to default");
  });
  for (const dialog of [recordDialog, designerDialog, byId("rename-dialog"), byId("hidden-items-dialog")]) {
    dialog.querySelectorAll("[data-close-dialog]").forEach((button) => button.addEventListener("click", () => dialog.close()));
    dialog.addEventListener("click", (event) => {
      if (event.target === dialog) dialog.close();
    });
  }
}

function initializeAppearance() {
  try {
    const saved = JSON.parse(localStorage.getItem("bkg-workspace-appearance") || "{}");
    applyAppearance({ ...defaults, ...saved });
  } catch {
    applyAppearance(defaults);
  }
}

initializeAppearance();
state.preferences = loadExplorerPreferences();
setupEvents();
loadTables();

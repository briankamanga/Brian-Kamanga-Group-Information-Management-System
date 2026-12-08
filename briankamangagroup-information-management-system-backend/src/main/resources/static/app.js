const state = {
  tables: [],
  table: null,
  page: 0,
  size: 100,
  total: 0,
  records: [],
  mode: "create",
  editingRecord: null,
  showAllGroups: false,
  showAllTables: false,
  selectedSchema: null,
  recordCountRequestId: 0,
  connectionAvailable: null,
  connectionCheckPromise: null,
  renameTarget: null,
  currentUser: null,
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
const passwordDialog = byId("password-dialog");
const logoutDialog = byId("logout-confirm-dialog");
const actionConfirmDialog = byId("action-confirm-dialog");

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

function confirmSignOut() {
  return new Promise((resolve) => {
    logoutDialog.addEventListener("close", () => {
      resolve(logoutDialog.returnValue === "sign-out");
    }, { once: true });
    logoutDialog.returnValue = "";
    logoutDialog.showModal();
  });
}

function safeText(value) {
  if (value === null || value === undefined || value === "") return "—";
  if (typeof value === "object") return JSON.stringify(value);
  return String(value);
}

function updateGreeting() {
  if (!state.currentUser) return;
  const hour = new Date().getHours();
  const greeting = hour < 12 ? "Good morning" : hour < 17 ? "Good afternoon" : "Good evening";
  byId("greeting-text").textContent = `${greeting}, ${state.currentUser.username}`;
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

function setConnectionStatus(
  connected,
  label = connected ? "Connected" : "Connection unavailable",
  showRecovery = !connected
) {
  state.connectionAvailable = connected;
  byId("connection-label").textContent = label;
  document.querySelector(".connection-dot").classList.toggle("online", connected);
  byId("stat-status").textContent = connected ? "Connected" : "Offline";
  byId("stat-status").classList.toggle("status-online", connected);
  byId("database-topbar-label").classList.toggle("offline", !connected);
  byId("database-topbar-text").textContent = connected ? "Connected database" : "Database unavailable";
  byId("connection-recovery-title").textContent = connected
    ? "Database responded, but workspace tables did not load"
    : "Database connection unavailable";
  byId("connection-recovery").classList.toggle("hidden", !showRecovery);
  const reconnectButton = byId("reconnect-database");
  if (!reconnectButton.disabled) reconnectButton.textContent = connected ? "Reload tables" : "Reconnect";
}

async function request(path, options = {}) {
  const method = (options.method || "GET").toUpperCase();
  const { timeoutMs = 60_000, ...fetchOptions } = options;
  const headers = { "Content-Type": "application/json", ...options.headers };
  if (!["GET", "HEAD", "OPTIONS"].includes(method) && !headers["X-XSRF-TOKEN"]) {
    headers["X-XSRF-TOKEN"] = await getCsrfToken();
  }
  const controller = new AbortController();
  const timeout = window.setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetch(path, {
      ...fetchOptions,
      method,
      headers,
      signal: controller.signal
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
      const error = new Error(message);
      error.status = response.status;
      throw error;
    }
    if (response.status === 204 || response.status === 201) return null;
    return response.json();
  } catch (error) {
    if (error.name === "AbortError") {
      throw new Error(`Request timed out after ${Math.round(timeoutMs / 1000)} seconds.`);
    }
    throw error;
  } finally {
    window.clearTimeout(timeout);
  }
}

async function getCsrfToken() {
  const cookie = document.cookie.split("; ").find((item) => item.startsWith("XSRF-TOKEN="));
  if (cookie) return decodeURIComponent(cookie.slice("XSRF-TOKEN=".length));
  const response = await fetch("/api/auth/csrf");
  if (!response.ok) throw new Error("Could not start a secure session");
  const body = await response.json();
  return body.token;
}

function tableLabel(table) {
  return state.preferences.tableLabels[table.id]
    || table.name.replace(/([a-z0-9])([A-Z])/g, "$1 $2").replace(/[_-]+/g, " ");
}

function schemaGroupKey(table) {
  return table.schema ? `schema:${table.schema}` : "schema:default";
}

function schemaColorClass(key) {
  let hash = 0;
  for (const character of key) {
    hash = (hash * 31 + character.charCodeAt(0)) >>> 0;
  }
  return `schema-tone-${hash % 6}`;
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
  byId("nav-overview").classList.toggle("active", !tableId && !state.selectedSchema);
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
    group.className = `schema-group ${schemaColorClass(key)}`;
    group.classList.toggle("selected", state.selectedSchema === key);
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
      showSchemaGroup(key);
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
      button.classList.add(schemaColorClass(key));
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
  if ((state.table && schemaGroupKey(state.table) === key) || state.selectedSchema === key) {
    state.selectedSchema = null;
    showOverview();
  }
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
  const allVisibleTables = visibleTables();
  const availableTables = state.selectedSchema
    ? allVisibleTables.filter((table) => schemaGroupKey(table) === state.selectedSchema)
    : allVisibleTables;
  const groupedTables = new Map();
  for (const table of availableTables) {
    const key = schemaGroupKey(table);
    if (!groupedTables.has(key)) groupedTables.set(key, []);
    groupedTables.get(key).push(table);
  }
  const showingGroups = !state.selectedSchema;
  const selectedTable = state.selectedSchema
    ? state.tables.find((table) => schemaGroupKey(table) === state.selectedSchema)
    : null;
  const heading = byId("table-list-heading");
  const description = byId("table-list-description");
  heading.textContent = showingGroups ? "Your schema groups" : schemaGroupLabel(selectedTable);
  description.textContent = showingGroups
    ? `${groupedTables.size} ${groupedTables.size === 1 ? "group" : "groups"} · Choose a schema to see its tables.`
    : `${availableTables.length} ${availableTables.length === 1 ? "table" : "tables"} in this schema.`;
  byId("show-all-groups").classList.toggle("hidden", !state.selectedSchema);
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
  if (showingGroups) {
    const groups = [...groupedTables.entries()];
    for (const [key, tables] of groups.slice(0, state.showAllGroups ? groups.length : 6)) {
      const card = document.createElement("button");
      card.type = "button";
      card.className = `table-card ${schemaColorClass(key)}`;
      card.innerHTML = `<div class="table-card-top"><span class="table-card-icon">▱</span><span class="table-card-arrow" aria-hidden="true">→</span></div><h3>${escapeHtml(schemaGroupLabel(tables[0]))}</h3><p>${tables.length} ${tables.length === 1 ? "table" : "tables"} · Database schema</p>`;
      card.addEventListener("click", () => showSchemaGroup(key));
      container.append(card);
    }
    byId("view-all-tables").classList.toggle("hidden", groups.length <= 6);
    byId("view-all-tables").textContent = state.showAllGroups ? "Show fewer ↑" : "View all groups →";
    return;
  }
  for (const table of availableTables.slice(0, state.showAllTables ? availableTables.length : 6)) {
    const card = document.createElement("button");
    card.type = "button";
    card.className = `table-card ${schemaColorClass(schemaGroupKey(table))}`;
    card.innerHTML = `<div class="table-card-top"><span class="table-card-icon">▤</span><span class="table-card-arrow" aria-hidden="true">↗</span></div><h3>${escapeHtml(tableLabel(table))}</h3><p>${table.columns.length} fields · ${table.writable ? "Editable" : "Read only"}</p>`;
    card.addEventListener("click", () => openTable(table));
    container.append(card);
  }
  byId("view-all-tables").classList.toggle("hidden", availableTables.length <= 6);
  byId("view-all-tables").textContent = state.showAllTables ? "Show fewer ↑" : "View all →";
}

async function updateOverviewRecordCount(tables) {
  const requestId = ++state.recordCountRequestId;
  const metric = byId("stat-records");
  if (!state.connectionAvailable) {
    metric.textContent = "—";
    return;
  }
  metric.textContent = "…";
  metric.removeAttribute("title");
  let total = 0;
  try {
    for (let index = 0; index < tables.length; index += 4) {
      const batch = tables.slice(index, index + 4);
      const counts = await Promise.all(batch.map(async (table) => {
        const params = new URLSearchParams({ table: table.id, page: "0", size: "1" });
        const result = await request(`/api/database/records?${params}`);
        return result.totalElements;
      }));
      total += counts.reduce((sum, count) => sum + count, 0);
    }
    if (requestId === state.recordCountRequestId) metric.textContent = total.toLocaleString();
  } catch (error) {
    if (requestId === state.recordCountRequestId) {
      metric.textContent = "Unavailable";
      metric.title = error.message;
      showToast(`Could not count records in this view: ${error.message}`);
    }
  }
}

function showOverview() {
  state.table = null;
  state.selectedSchema = null;
  state.showAllGroups = false;
  overviewView.classList.remove("hidden");
  tableView.classList.add("hidden");
  configurationView.classList.add("hidden");
  byId("stat-tables").textContent = String(visibleTables().length);
  byId("stat-records").textContent = "—";
  byId("breadcrumb-current").textContent = "Overview";
  renderTableCards();
  renderNavigation();
  setActiveNavigation(null);
  updateOverviewRecordCount(visibleTables());
}

function showSchemaGroup(key) {
  state.selectedSchema = key;
  state.showAllGroups = false;
  state.showAllTables = false;
  state.table = null;
  overviewView.classList.remove("hidden");
  tableView.classList.add("hidden");
  configurationView.classList.add("hidden");
  const table = state.tables.find((candidate) => schemaGroupKey(candidate) === key);
  byId("breadcrumb-current").textContent = schemaGroupLabel(table);
  renderNavigation();
  renderTableCards();
  byId("stat-tables").textContent = String(visibleTables().length);
  updateOverviewRecordCount(visibleTables().filter((candidate) => schemaGroupKey(candidate) === key));
}

async function loadTables() {
  if (state.connectionCheckPromise) return state.connectionCheckPromise;
  state.connectionCheckPromise = (async () => {
    let connectionVerified = false;
    try {
      await request("/api/database/health", { timeoutMs: 10_000 });
      connectionVerified = true;
      setConnectionStatus(true);
      state.tables = await request("/api/database/tables", { timeoutMs: 20_000 });
      setConnectionStatus(true);
      renderNavigation();
      renderTableCards();
      if (state.tables.length === 0) {
        overviewView.classList.add("hidden");
        tableView.classList.add("hidden");
        configurationView.classList.remove("hidden");
        byId("stat-tables").textContent = "0";
        setConnectionStatus(true, "No tables enabled");
        return true;
      }
      showOverview();
      return true;
    } catch (error) {
      if (error.status === 401) {
        window.location.replace("/login.html");
        return false;
      }
      setConnectionStatus(
        connectionVerified,
        connectionVerified ? "Connected; tables unavailable" : "Connection unavailable",
        true
      );
      byId("connection-recovery-message").textContent = connectionVerified
        ? `The database responded, but its workspace tables could not be loaded. ${error.message}`
        : `Could not reach the configured database. ${error.message}`;
      byId("stat-tables").textContent = "—";
      byId("stat-records").textContent = "—";
      overviewView.classList.remove("hidden");
      tableView.classList.add("hidden");
      configurationView.classList.add("hidden");
      showToast(error.message);
      return false;
    }
  })();
  try {
    return await state.connectionCheckPromise;
  } finally {
    state.connectionCheckPromise = null;
  }
}

function openTable(table) {
  state.recordCountRequestId++;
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
    if (!error.status || error.status >= 500 || error.message.startsWith("Request timed out")) {
      setConnectionStatus(false);
      byId("connection-recovery-message").textContent =
        `The database stopped responding. Return to Overview and reconnect. ${error.message}`;
    }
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
  if (table.writable || table.activationSupported) {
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
    if (table.writable || table.activationSupported) {
      const actionsCell = document.createElement("td");
      const actions = document.createElement("div");
      actions.className = "row-actions";
      if (table.writable) {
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
      }
      if (table.activationSupported) {
        const activeValue = valueFor(record, "is_active");
        const isActive = activeValue === true || activeValue === 1 || activeValue === "1";
        const toggle = document.createElement("button");
        toggle.type = "button";
        toggle.className = `row-action ${isActive ? "delete" : ""}`;
        toggle.textContent = isActive ? "Deactivate" : "Activate";
        toggle.addEventListener("click", () => toggleRecordActive(record, !isActive));
        actions.append(toggle);
      }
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

async function toggleRecordActive(record, active) {
  const action = active ? "activate" : "deactivate";
  if (!await confirmAction(
    `Confirm ${action}`,
    `${active ? "Activate" : "Deactivate"} this record in ${tableLabel(state.table)}?`,
    `${active ? "Activate" : "Deactivate"} record`,
    !active
  )) return;
  const params = new URLSearchParams({ table: state.table.id });
  try {
    await request(`/api/database/records/activation?${params}`, {
      method: "PATCH",
      body: JSON.stringify({ key: recordKey(record), active })
    });
    showToast(`Record ${active ? "activated" : "deactivated"}`);
    await loadRecords();
  } catch (error) {
    showToast(`Could not ${action} record: ${error.message}`);
  }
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

function isManagedRecordField(columnName) {
  return new Set([
    "created_by", "created_date", "modified_by", "modified_date",
    "deactivated_by", "deactivated_date", "is_active"
  ]).has(columnName.toLowerCase());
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
    if (column.generated || isManagedRecordField(column.name) || (isEdit && column.primaryKey)) continue;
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
  event?.preventDefault();
  if (!byId("record-form").reportValidity()) return;
  const values = collectFormValues();
  const params = new URLSearchParams({ table: state.table.id });
  const isEdit = state.mode === "edit";
  if (!await confirmAction(
    isEdit ? "Confirm record update" : "Confirm new record",
    `${isEdit ? "Save changes to" : "Add a record to"} ${tableLabel(state.table)}?`,
    isEdit ? "Save changes" : "Create record"
  )) return;
  const saveButton = byId("save-record");
  saveButton.disabled = true;
  saveButton.textContent = isEdit ? "Updating…" : "Creating…";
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
  } finally {
    saveButton.disabled = false;
    saveButton.textContent = isEdit ? "Save changes" : "Create record";
  }
}

async function deleteRecord(record) {
  const key = recordKey(record);
  if (!await confirmAction(
    "Delete record?",
    `Permanently delete this record from ${tableLabel(state.table)}? This cannot be undone.`,
    "Delete record",
    true
  )) return;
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

async function changePassword(event) {
  event.preventDefault();
  const newPassword = byId("new-password").value;
  const error = byId("password-error");
  if (newPassword !== byId("confirm-password").value) {
    error.textContent = "The new passwords do not match.";
    error.classList.remove("hidden");
    return;
  }
  try {
    await request("/api/auth/change-password", {
      method: "POST",
      body: JSON.stringify({
        currentPassword: byId("current-password").value,
        newPassword
      })
    });
    passwordDialog.close();
    byId("password-form").reset();
    showToast("Password updated successfully");
  } catch (requestError) {
    error.textContent = requestError.message;
    error.classList.remove("hidden");
  }
}

async function bootstrapWorkspace() {
  try {
    state.currentUser = await request("/api/auth/me", { timeoutMs: 20_000 });
    byId("current-user-label").textContent = state.currentUser.username;
    updateGreeting();
    window.setInterval(updateGreeting, 60_000);
    document.querySelector(".user-avatar").textContent =
      state.currentUser.username.slice(0, 2).toUpperCase();
    const permissions = new Set(state.currentUser.permissions);
    byId("manage-accounts-link").classList.toggle(
      "hidden",
      !permissions.has("users:read") && !permissions.has("roles:read"));
    await loadTables();
  } catch (error) {
    if (error.status === 401) {
      window.location.replace("/login.html");
      return;
    }
    byId("connection-label").textContent = "Unavailable";
    setConnectionStatus(false);
    byId("connection-recovery-message").textContent =
      `Could not check the configured database. ${error.message}`;
    byId("stat-tables").textContent = "—";
    byId("stat-records").textContent = "—";
    overviewView.classList.remove("hidden");
    tableView.classList.add("hidden");
    configurationView.classList.add("hidden");
    showToast(`Could not load your account: ${error.message}`);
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
  byId("nav-overview").addEventListener("click", async () => {
    showOverview();
    await loadTables();
  });
  byId("show-all-groups").addEventListener("click", async () => {
    state.selectedSchema = null;
    state.showAllTables = false;
    showOverview();
    await loadTables();
  });
  [byId("open-designer"), byId("top-customize"), byId("overview-designer")].forEach((button) => button.addEventListener("click", openDesigner));
  byId("browse-tables").addEventListener("click", () => {
    const firstTable = visibleTables()[0];
    if (firstTable) showSchemaGroup(schemaGroupKey(firstTable));
    else showToast("Enable tables with CRUD_ALLOWED_TABLES to get started");
  });
  byId("view-all-tables").addEventListener("click", () => {
    if (state.selectedSchema) state.showAllTables = !state.showAllTables;
    else state.showAllGroups = !state.showAllGroups;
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
  byId("reconnect-database").addEventListener("click", async (event) => {
    const button = event.currentTarget;
    button.disabled = true;
    button.textContent = "Reconnecting…";
    try {
      if (await loadTables()) showToast("Database connection restored");
    } finally {
      button.disabled = false;
      button.textContent = state.connectionAvailable ? "Reload tables" : "Reconnect";
    }
  });
  byId("manage-hidden-open").addEventListener("click", openHiddenItems);
  byId("change-password-open").addEventListener("click", () => {
    byId("password-error").classList.add("hidden");
    passwordDialog.showModal();
  });
  byId("password-form").addEventListener("submit", changePassword);
  byId("logout-button").addEventListener("click", async () => {
    if (!await confirmSignOut()) return;
    try {
      await request("/api/auth/logout", { method: "POST" });
      window.location.replace("/login.html");
    } catch (error) {
      showToast(`Could not sign out: ${error.message}`);
    }
  });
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
  for (const dialog of [recordDialog, designerDialog, byId("rename-dialog"), byId("hidden-items-dialog"), passwordDialog]) {
    dialog.querySelectorAll("[data-close-dialog]").forEach((button) => button.addEventListener("click", () => dialog.close()));
    dialog.addEventListener("click", (event) => {
      if (event.target === dialog) dialog.close();
    });
  }
  logoutDialog.addEventListener("click", (event) => {
    if (event.target === logoutDialog) logoutDialog.close("cancel");
  });
  document.addEventListener("visibilitychange", () => {
    if (!document.hidden) updateGreeting();
  });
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
bootstrapWorkspace();

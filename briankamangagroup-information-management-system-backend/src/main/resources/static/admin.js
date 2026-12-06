const adminState = {
  user: null,
  permissions: new Set(),
  users: [],
  roles: [],
  permissionCatalog: [],
  editingUser: null,
  editingRole: null,
  resettingUser: null,
  toastTimer: null
};

const adminById = (id) => document.getElementById(id);
const userDialog = adminById("user-dialog");
const roleDialog = adminById("role-dialog");
const resetDialog = adminById("reset-dialog");
const passwordDialog = adminById("admin-password-dialog");
const logoutDialog = adminById("logout-confirm-dialog");

function confirmSignOut() {
  return new Promise((resolve) => {
    logoutDialog.addEventListener("close", () => {
      resolve(logoutDialog.returnValue === "sign-out");
    }, { once: true });
    logoutDialog.returnValue = "";
    logoutDialog.showModal();
  });
}

function escapeAdminText(value) {
  return String(value ?? "").replace(/[&<>"']/g, (character) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;"
  })[character]);
}

function showAdminToast(message) {
  const toast = adminById("admin-toast");
  toast.textContent = message;
  toast.classList.add("visible");
  window.clearTimeout(adminState.toastTimer);
  adminState.toastTimer = window.setTimeout(() => toast.classList.remove("visible"), 3200);
}

async function adminCsrfToken() {
  const cookie = document.cookie.split("; ").find((item) => item.startsWith("XSRF-TOKEN="));
  if (cookie) return decodeURIComponent(cookie.slice("XSRF-TOKEN=".length));
  const response = await fetch("/api/auth/csrf");
  if (!response.ok) throw new Error("Could not start a secure request.");
  return (await response.json()).token;
}

async function adminRequest(path, options = {}) {
  const method = (options.method || "GET").toUpperCase();
  const headers = { "Content-Type": "application/json", ...options.headers };
  if (!["GET", "HEAD", "OPTIONS"].includes(method)) headers["X-XSRF-TOKEN"] = await adminCsrfToken();
  const response = await fetch(path, { ...options, method, headers });
  if (!response.ok) {
    let message = `Request failed (${response.status})`;
    const body = await response.json().catch(() => null);
    if (body?.detail || body?.message || body?.error) message = body.detail || body.message || body.error;
    const error = new Error(message);
    error.status = response.status;
    throw error;
  }
  if (response.status === 204 || response.status === 201) return null;
  return response.json();
}

function setAlert(message) {
  const alert = adminById("admin-alert");
  alert.textContent = message;
  alert.classList.remove("hidden");
}

function can(permission) {
  return adminState.permissions.has(permission);
}

function renderTabs() {
  const usersAllowed = can("users:read");
  const rolesAllowed = can("roles:read");
  adminById("users-tab").classList.toggle("hidden", !usersAllowed);
  adminById("roles-tab").classList.toggle("hidden", !rolesAllowed);
  if (!usersAllowed && rolesAllowed) showAdminTab("roles");
  else showAdminTab("users");
}

function showAdminTab(tab) {
  const users = tab === "users";
  adminById("users-tab").classList.toggle("active", users);
  adminById("roles-tab").classList.toggle("active", !users);
  adminById("users-panel").classList.toggle("hidden", !users);
  adminById("roles-panel").classList.toggle("hidden", users);
}

function renderUsers() {
  const body = adminById("users-body");
  body.replaceChildren();
  adminById("users-empty").classList.toggle("hidden", adminState.users.length > 0);
  for (const user of adminState.users) {
    const row = document.createElement("tr");
    const username = document.createElement("td");
    username.className = "admin-user-name";
    username.textContent = user.username;
    const roles = document.createElement("td");
    const chips = document.createElement("div");
    chips.className = "admin-role-chips";
    for (const role of user.roles) {
      const chip = document.createElement("span");
      chip.className = "admin-role-chip";
      chip.textContent = role;
      chips.append(chip);
    }
    if (!user.roles.length) chips.textContent = "No roles";
    roles.append(chips);
    const status = document.createElement("td");
    const badge = document.createElement("span");
    badge.className = `admin-status ${user.enabled ? "" : "disabled"}`;
    badge.textContent = user.enabled ? "Enabled" : "Disabled";
    status.append(badge);
    const actionsCell = document.createElement("td");
    const actions = document.createElement("div");
    actions.className = "admin-actions";
    if (can("users:update") && can("users:assign-roles")) {
      actions.append(adminAction("Edit", () => openUserDialog(user)));
    }
    if (can("users:reset-password")) {
      actions.append(adminAction("Reset password", () => openResetDialog(user)));
    }
    if (can("users:delete")) {
      actions.append(adminAction("Delete", () => deleteUser(user), true));
    }
    actionsCell.append(actions);
    row.append(username, roles, status, actionsCell);
    body.append(row);
  }
  adminById("add-user").classList.toggle(
    "hidden", !(can("users:create") && can("users:assign-roles")));
}

function renderRoles() {
  const body = adminById("roles-body");
  body.replaceChildren();
  adminById("roles-empty").classList.toggle("hidden", adminState.roles.length > 0);
  for (const role of adminState.roles) {
    const row = document.createElement("tr");
    const name = document.createElement("td");
    name.className = "admin-user-name";
    name.textContent = role.name;
    const description = document.createElement("td");
    description.textContent = role.description || "—";
    const permissions = document.createElement("td");
    permissions.textContent = `${role.permissions.length} permissions`;
    const actionsCell = document.createElement("td");
    const actions = document.createElement("div");
    actions.className = "admin-actions";
    const protectedRole = role.name === "super_user_role";
    if (!protectedRole && can("roles:update") && can("roles:assign-permissions")) {
      actions.append(adminAction("Edit", () => openRoleDialog(role)));
    }
    if (!protectedRole && can("roles:delete")) {
      actions.append(adminAction("Delete", () => deleteRole(role), true));
    }
    if (protectedRole) actions.textContent = "Protected · all permissions";
    actionsCell.append(actions);
    row.append(name, description, permissions, actionsCell);
    body.append(row);
  }
  adminById("add-role").classList.toggle(
    "hidden", !(can("roles:create") && can("roles:assign-permissions")));
}

function adminAction(label, action, danger = false) {
  const button = document.createElement("button");
  button.type = "button";
  button.className = `row-action ${danger ? "delete" : ""}`;
  button.textContent = label;
  button.addEventListener("click", action);
  return button;
}

function renderRoleCheckboxes(container, selected = []) {
  container.replaceChildren();
  for (const role of adminState.roles) {
    const label = document.createElement("label");
    label.className = "check-option";
    const checkbox = document.createElement("input");
    checkbox.type = "checkbox";
    checkbox.value = String(role.id);
    checkbox.checked = selected.includes(role.id);
    const name = document.createElement("span");
    name.textContent = role.name;
    label.append(checkbox, name);
    container.append(label);
  }
  if (!adminState.roles.length) container.textContent = "Create a role before assigning access.";
}

function selectedRoleIds() {
  return [...adminById("user-role-options").querySelectorAll("input:checked")]
    .map((input) => Number(input.value));
}

function openUserDialog(user = null) {
  adminState.editingUser = user;
  const editing = Boolean(user);
  adminById("user-dialog-title").textContent = editing ? "Edit user" : "Add user";
  adminById("user-dialog-description").textContent = editing
    ? "Update this account's name, status, and assigned roles."
    : "Set a username, initial password, and role assignments.";
  adminById("user-username").value = user?.username || "";
  adminById("initial-password-field").classList.toggle("hidden", editing);
  adminById("user-password").required = !editing;
  adminById("user-enabled-field").classList.toggle("hidden", !editing);
  adminById("user-enabled").checked = user?.enabled ?? true;
  renderRoleCheckboxes(adminById("user-role-options"), user?.roles
    .map((name) => adminState.roles.find((role) => role.name === name)?.id)
    .filter((id) => id !== undefined) || []);
  adminById("user-form-error").classList.add("hidden");
  userDialog.showModal();
}

function renderPermissionCheckboxes(selected = []) {
  const container = adminById("permission-options");
  container.replaceChildren();
  for (const permission of adminState.permissionCatalog) {
    const label = document.createElement("label");
    label.className = "check-option";
    const checkbox = document.createElement("input");
    checkbox.type = "checkbox";
    checkbox.value = permission;
    checkbox.checked = selected.includes(permission);
    const name = document.createElement("span");
    name.textContent = permission;
    label.append(checkbox, name);
    container.append(label);
  }
}

function openRoleDialog(role = null) {
  adminState.editingRole = role;
  adminById("role-dialog-title").textContent = role ? "Edit role" : "Add role";
  adminById("role-name").value = role?.name || "";
  adminById("role-name").disabled = Boolean(role);
  adminById("role-description").value = role?.description || "";
  renderPermissionCheckboxes(role?.permissions || []);
  adminById("role-form-error").classList.add("hidden");
  roleDialog.showModal();
}

async function submitUser(event) {
  event.preventDefault();
  const user = adminState.editingUser;
  const editing = Boolean(user);
  const path = editing ? `/api/admin/users/${user.id}` : "/api/admin/users";
  const payload = {
    username: adminById("user-username").value.trim(),
    roleIds: selectedRoleIds()
  };
  if (editing) payload.enabled = adminById("user-enabled").checked;
  else payload.password = adminById("user-password").value;
  try {
    await adminRequest(path, {
      method: editing ? "PUT" : "POST",
      body: JSON.stringify(payload)
    });
    userDialog.close();
    showAdminToast(editing ? "User updated" : "User created");
    await loadAdminData();
  } catch (error) {
    adminById("user-form-error").textContent = error.message;
    adminById("user-form-error").classList.remove("hidden");
  }
}

async function submitRole(event) {
  event.preventDefault();
  const role = adminState.editingRole;
  const payload = {
    name: adminById("role-name").value.trim(),
    description: adminById("role-description").value.trim(),
    permissions: [...adminById("permission-options").querySelectorAll("input:checked")]
      .map((input) => input.value)
  };
  try {
    await adminRequest(role ? `/api/admin/roles/${role.id}` : "/api/admin/roles", {
      method: role ? "PUT" : "POST",
      body: JSON.stringify(payload)
    });
    roleDialog.close();
    showAdminToast(role ? "Role updated" : "Role created");
    await loadAdminData();
  } catch (error) {
    adminById("role-form-error").textContent = error.message;
    adminById("role-form-error").classList.remove("hidden");
  }
}

function openResetDialog(user) {
  adminState.resettingUser = user;
  adminById("reset-description").textContent = `Set a new password for ${user.username}.`;
  adminById("reset-password").value = "";
  adminById("reset-form-error").classList.add("hidden");
  resetDialog.showModal();
}

async function resetUserPassword(event) {
  event.preventDefault();
  try {
    await adminRequest(`/api/admin/users/${adminState.resettingUser.id}/password`, {
      method: "POST",
      body: JSON.stringify({ newPassword: adminById("reset-password").value })
    });
    resetDialog.close();
    showAdminToast("Password reset. Share the temporary password securely.");
  } catch (error) {
    adminById("reset-form-error").textContent = error.message;
    adminById("reset-form-error").classList.remove("hidden");
  }
}

async function deleteUser(user) {
  if (!window.confirm(`Delete user "${user.username}"?`)) return;
  try {
    await adminRequest(`/api/admin/users/${user.id}`, { method: "DELETE" });
    showAdminToast("User deleted");
    await loadAdminData();
  } catch (error) {
    showAdminToast(error.message);
  }
}

async function deleteRole(role) {
  if (!window.confirm(`Delete role "${role.name}"?`)) return;
  try {
    await adminRequest(`/api/admin/roles/${role.id}`, { method: "DELETE" });
    showAdminToast("Role deleted");
    await loadAdminData();
  } catch (error) {
    showAdminToast(error.message);
  }
}

async function changeAdminPassword(event) {
  event.preventDefault();
  const errorBox = adminById("admin-password-error");
  const newPassword = adminById("admin-new-password").value;
  if (newPassword !== adminById("admin-confirm-password").value) {
    errorBox.textContent = "The new passwords do not match.";
    errorBox.classList.remove("hidden");
    return;
  }
  try {
    await adminRequest("/api/auth/change-password", {
      method: "POST",
      body: JSON.stringify({
        currentPassword: adminById("admin-current-password").value,
        newPassword
      })
    });
    passwordDialog.close();
    adminById("admin-password-form").reset();
    showAdminToast("Password changed successfully");
  } catch (error) {
    errorBox.textContent = error.message;
    errorBox.classList.remove("hidden");
  }
}

async function loadAdminData() {
  const jobs = [];
  if (can("users:read")) {
    jobs.push(adminRequest("/api/admin/users").then((users) => {
      adminState.users = users;
      renderUsers();
    }));
  }
  if (can("roles:read")) {
    jobs.push(
      adminRequest("/api/admin/roles").then((roles) => {
        adminState.roles = roles;
        renderRoles();
      }),
      adminRequest("/api/admin/permissions").then((permissions) => {
        adminState.permissionCatalog = permissions;
      })
    );
  }
  await Promise.all(jobs);
}

async function initializeAdmin() {
  try {
    adminState.user = await adminRequest("/api/auth/me");
    adminState.permissions = new Set(adminState.user.permissions);
    adminById("admin-current-user").textContent = adminState.user.username;
    if (!can("users:read") && !can("roles:read")) {
      adminById("admin-denied").classList.remove("hidden");
      return;
    }
    adminById("admin-content").classList.remove("hidden");
    renderTabs();
    await loadAdminData();
  } catch (error) {
    if (error.status === 401) {
      window.location.replace("/login.html");
      return;
    }
    setAlert(error.message);
  }
}

adminById("users-tab").addEventListener("click", () => showAdminTab("users"));
adminById("roles-tab").addEventListener("click", () => showAdminTab("roles"));
adminById("add-user").addEventListener("click", () => openUserDialog());
adminById("add-role").addEventListener("click", () => openRoleDialog());
adminById("user-form").addEventListener("submit", submitUser);
adminById("role-form").addEventListener("submit", submitRole);
adminById("reset-form").addEventListener("submit", resetUserPassword);
adminById("admin-password-form").addEventListener("submit", changeAdminPassword);
adminById("admin-change-password").addEventListener("click", () => {
  adminById("admin-password-error").classList.add("hidden");
  passwordDialog.showModal();
});
adminById("admin-logout").addEventListener("click", async () => {
  if (!await confirmSignOut()) return;
  try {
    await adminRequest("/api/auth/logout", { method: "POST" });
    window.location.replace("/login.html");
  } catch (error) {
    setAlert(error.message);
  }
});
for (const dialog of [userDialog, roleDialog, resetDialog, passwordDialog]) {
  dialog.querySelectorAll("[data-close]").forEach((button) => {
    button.addEventListener("click", () => dialog.close());
  });
  dialog.addEventListener("click", (event) => {
    if (event.target === dialog) dialog.close();
  });
}
logoutDialog.addEventListener("click", (event) => {
  if (event.target === logoutDialog) logoutDialog.close("cancel");
});
initializeAdmin();

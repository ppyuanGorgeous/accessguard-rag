// AccessGuard RAG demo frontend - plain JS, no build step, no framework.
// Talks to identity-service, ingestion-service, retrieval-service and
// audit-service. Base URLs live in config.js.

const AVATAR_COLORS = [
  "#2563eb", "#7c3aed", "#0891b2", "#c026d3",
  "#ea580c", "#0d9488", "#4f46e5", "#db2777",
];

const PRESET_QUESTIONS = [
  "What are the engineering priorities for this quarter?",
  "What is the PTO policy?",
  "What are our API design guidelines?",
  "What happened in the last security incident?",
];

const state = {
  tenants: [],
  principalsByTenant: {},   // tenantId -> principal[]
  groupsOfUser: {},         // principalId -> groupId[]
  documents: [],            // documents of the acting tenant
  permsByDoc: {},           // documentId -> permission[]
  access: [],               // [{document, allowed, reason}]
  actingAs: null,           // {tenantId, tenantName, principalId, displayName, token, colour}
  selectedDocId: null,
  lastRetrievedDocIds: [],
};

// ---------- fetch helpers ----------

async function toError(res) {
  let body = "";
  try { body = await res.text(); } catch { /* ignore */ }
  let detail = body;
  try {
    const parsed = JSON.parse(body);
    detail = parsed.detail || parsed.message || parsed.error || body;
  } catch { /* plain text */ }
  return new Error(`${res.status} ${res.statusText}${detail ? ` — ${detail}` : ""}`);
}

async function apiGet(url, token) {
  const res = await fetch(url, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
  if (!res.ok) throw await toError(res);
  return res.json();
}

async function apiSend(method, url, body, token) {
  const headers = { "Content-Type": "application/json" };
  if (token) headers.Authorization = `Bearer ${token}`;
  const res = await fetch(url, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  if (!res.ok) throw await toError(res);
  const text = await res.text();
  return text ? JSON.parse(text) : null;
}

const fmtTime = (iso) => (iso ? new Date(iso).toLocaleString() : "—");
const shortId = (id) => (id ? String(id).slice(0, 8) : "—");
const initials = (name) =>
  (name || "?").replace(/\(.*?\)/g, "").trim().split(/\s+/).slice(0, 2).map((w) => w[0]).join("").toUpperCase();

function principalById(tenantId, id) {
  return (state.principalsByTenant[tenantId] || []).find((p) => p.id === id);
}
function principalName(tenantId, id) {
  const p = principalById(tenantId, id);
  return p ? p.displayName : shortId(id);
}

// ---------- tabs ----------

document.querySelectorAll(".tab-btn").forEach((btn) => {
  btn.addEventListener("click", () => {
    document.querySelectorAll(".tab-btn").forEach((b) => b.classList.remove("active"));
    document.querySelectorAll(".tab-panel").forEach((p) => p.classList.remove("active"));
    btn.classList.add("active");
    document.getElementById(`tab-${btn.dataset.tab}`).classList.add("active");
    if (btn.dataset.tab === "access") renderAccessList();
    if (btn.dataset.tab === "audit") { loadQueryHistory(); populateHistoryDocSelect(); }
  });
});

// ---------- identity ----------

const userSelect = document.getElementById("userSelect");
userSelect.addEventListener("change", () => {
  const [tenantId, principalId] = userSelect.value.split("::");
  switchUser(tenantId, principalId);
});

async function bootstrap() {
  state.tenants = await apiGet(`${CONFIG.identityBaseUrl}/api/tenants`);

  for (const tenant of state.tenants) {
    const principals = await apiGet(`${CONFIG.identityBaseUrl}/api/tenants/${tenant.id}/principals`);
    state.principalsByTenant[tenant.id] = principals;

    // Group membership is only exposed per-group, so ask each group who its
    // members are and invert it into member -> groups.
    for (const group of principals.filter((p) => p.type === "GROUP")) {
      const members = await apiGet(
        `${CONFIG.identityBaseUrl}/api/tenants/${tenant.id}/groups/${group.id}/members`
      );
      for (const m of members) {
        (state.groupsOfUser[m.id] ||= []).push(group.id);
      }
    }
  }

  userSelect.innerHTML = "";
  let colourIndex = 0;
  for (const tenant of state.tenants) {
    const optgroup = document.createElement("optgroup");
    optgroup.label = tenant.name;
    for (const p of state.principalsByTenant[tenant.id].filter((x) => x.type === "USER")) {
      const opt = document.createElement("option");
      opt.value = `${tenant.id}::${p.id}`;
      opt.textContent = p.displayName;
      opt.dataset.colour = AVATAR_COLORS[colourIndex++ % AVATAR_COLORS.length];
      optgroup.appendChild(opt);
    }
    userSelect.appendChild(optgroup);
  }

  if (userSelect.options.length) {
    userSelect.selectedIndex = 0;
    const [tenantId, principalId] = userSelect.value.split("::");
    await switchUser(tenantId, principalId);
  }

  const presetRow = document.getElementById("presetRow");
  for (const q of PRESET_QUESTIONS) {
    const chip = document.createElement("button");
    chip.type = "button";
    chip.className = "preset-chip";
    chip.textContent = q;
    chip.addEventListener("click", () => {
      document.getElementById("questionInput").value = q;
      document.getElementById("askForm").requestSubmit();
    });
    presetRow.appendChild(chip);
  }
}

async function switchUser(tenantId, principalId) {
  const tenant = state.tenants.find((t) => t.id === tenantId);
  const principal = principalById(tenantId, principalId);
  const colour = userSelect.selectedOptions[0]?.dataset.colour || AVATAR_COLORS[0];

  const issued = await apiSend(
    "POST",
    `${CONFIG.identityBaseUrl}/api/tenants/${tenantId}/principals/${principalId}/token`
  );

  state.actingAs = {
    tenantId,
    tenantName: tenant ? tenant.name : shortId(tenantId),
    principalId,
    displayName: principal ? principal.displayName : shortId(principalId),
    token: issued.token,
    colour,
  };
  state.lastRetrievedDocIds = [];
  state.selectedDocId = null;

  renderIdentity();
  document.getElementById("askResult").classList.add("hidden");
  document.getElementById("askError").classList.add("hidden");
  document.getElementById("permDetail").classList.add("hidden");
  document.getElementById("permEmpty").classList.remove("hidden");

  await loadDocumentsAndAccess();
  if (document.getElementById("tab-audit").classList.contains("active")) {
    loadQueryHistory();
    populateHistoryDocSelect();
  }
}

function userPrincipalSet() {
  const { principalId } = state.actingAs;
  return [principalId, ...(state.groupsOfUser[principalId] || [])];
}

function renderIdentity() {
  const { displayName, tenantName, colour, tenantId, principalId } = state.actingAs;
  document.getElementById("identityCard").style.setProperty("--user-color", colour);
  document.getElementById("avatar").textContent = initials(displayName);
  document.getElementById("identityName").textContent = displayName;

  const groupIds = state.groupsOfUser[principalId] || [];
  const groupTags = groupIds
    .map((gid) => `<span class="group-tag">${principalName(tenantId, gid)}</span>`)
    .join("");
  document.getElementById("identityMeta").innerHTML =
    `${tenantName}${groupIds.length ? " · member of" + groupTags : " · no group memberships"}`;

  const chips = document.getElementById("principalChips");
  chips.innerHTML = "";
  for (const id of userPrincipalSet()) {
    const isGroup = id !== principalId;
    const chip = document.createElement("span");
    chip.className = `principal-chip${isGroup ? " is-group" : ""}`;
    chip.textContent = shortId(id);
    chip.title = isGroup ? `Group: ${principalName(tenantId, id)}` : "This user";
    chips.appendChild(chip);
  }

  document.getElementById("accessWho").textContent = displayName;
  document.getElementById("auditWho").textContent = `${displayName} — ${tenantName}`;
}

// ---------- access computation ----------

// Mirrors the rules the retrieval filter applies (see AclResolver /
// ChunkSearchService): deny beats everything, owner is always allowed
// otherwise, and group grants are matched against the user's resolved
// principal set rather than being expanded at write time.
function computeAccess(doc) {
  const { principalId, tenantId } = state.actingAs;
  const set = userPrincipalSet();
  const perms = state.permsByDoc[doc.id] || [];

  const denied = perms.find((p) => p.accessLevel === "DENY" && set.includes(p.principalId));
  if (denied) {
    const viaSelf = denied.principalId === principalId;
    return {
      allowed: false,
      reason: viaSelf
        ? "Explicit DENY on this user — overrides any group grant"
        : `Explicit DENY via group ${principalName(tenantId, denied.principalId)}`,
    };
  }
  if (doc.ownerPrincipalId === principalId) {
    return { allowed: true, reason: "Owner" };
  }
  if (perms.some((p) => p.accessLevel === "READ" && p.principalId === principalId)) {
    return { allowed: true, reason: "Direct grant" };
  }
  const viaGroup = perms.find(
    (p) => p.accessLevel === "READ" && p.principalId !== principalId && set.includes(p.principalId)
  );
  if (viaGroup) {
    return { allowed: true, reason: `Via group ${principalName(tenantId, viaGroup.principalId)}` };
  }
  return { allowed: false, reason: "No grant" };
}

async function loadDocumentsAndAccess() {
  const { tenantId } = state.actingAs;
  state.documents = await apiGet(`${CONFIG.ingestionBaseUrl}/api/tenants/${tenantId}/documents`);

  const results = await Promise.all(
    state.documents.map((doc) =>
      apiGet(`${CONFIG.identityBaseUrl}/api/tenants/${tenantId}/documents/${doc.id}/permissions`)
        .then((perms) => [doc.id, perms])
        .catch(() => [doc.id, []])
    )
  );
  state.permsByDoc = Object.fromEntries(results);

  state.access = state.documents
    .map((doc) => ({ doc, ...computeAccess(doc) }))
    .sort((a, b) => (a.allowed === b.allowed ? a.doc.title.localeCompare(b.doc.title) : a.allowed ? -1 : 1));

  renderAccessList();
}

function renderAccessList() {
  if (!state.actingAs) return;
  const list = document.getElementById("accessList");
  list.innerHTML = "";

  for (const entry of state.access) {
    const li = document.createElement("li");
    const wasRetrieved = state.lastRetrievedDocIds.includes(entry.doc.id);
    li.className = `access-item ${entry.allowed ? "allow" : "deny"}${
      entry.doc.id === state.selectedDocId ? " selected" : ""
    }`;
    li.innerHTML = `
      <div class="access-main">
        <div class="access-title">${entry.doc.title}</div>
        <div class="access-reason">${entry.reason}</div>
      </div>
      ${wasRetrieved ? '<span class="retrieved-tag">RETRIEVED</span>' : ""}
      <span class="badge ${entry.allowed ? "allow" : "deny"}">${entry.allowed ? "ALLOWED" : "DENIED"}</span>
    `;
    li.addEventListener("click", () => selectDocument(entry.doc.id));
    list.appendChild(li);
  }
}

// ---------- ask ----------

const askForm = document.getElementById("askForm");
const askButton = document.getElementById("askButton");
const askError = document.getElementById("askError");

askForm.addEventListener("submit", async (e) => {
  e.preventDefault();
  const question = document.getElementById("questionInput").value.trim();
  if (!question || !state.actingAs) return;

  askButton.disabled = true;
  askButton.textContent = "Asking…";
  askError.classList.add("hidden");

  try {
    const result = await apiSend(
      "POST",
      `${CONFIG.retrievalBaseUrl}/api/query`,
      { question },
      state.actingAs.token
    );

    document.getElementById("answerText").textContent = result.answer;

    const list = document.getElementById("citationsList");
    list.innerHTML = "";
    for (const c of result.citations) {
      const li = document.createElement("li");
      li.innerHTML = `
        <span class="cite-index">${c.index}</span>
        <span class="cite-title">${c.title}</span>
        <span class="cite-chunk">chunk ${c.chunkIndex}</span>
      `;
      list.appendChild(li);
    }
    if (!result.citations.length) {
      list.innerHTML = '<li><span class="cite-title">No accessible sources matched this question.</span></li>';
    }

    state.lastRetrievedDocIds = [...new Set(result.citations.map((c) => c.documentId))];

    const accessibleCount = state.access.filter((a) => a.allowed).length;
    const deniedCount = state.access.length - accessibleCount;
    document.getElementById("retrievalSummary").textContent =
      `${state.lastRetrievedDocIds.length} document(s) cited · ${accessibleCount} accessible to this user`;

    const note = document.getElementById("excludedNote");
    if (deniedCount > 0) {
      note.innerHTML = `<strong>${deniedCount} document(s)</strong> in this tenant were excluded by ACL filtering before the vector search ran — they were never candidates, not filtered out afterwards.`;
      note.classList.remove("hidden");
    } else {
      note.classList.add("hidden");
    }

    document.getElementById("askResult").classList.remove("hidden");
    renderAccessList();
  } catch (err) {
    askError.textContent = err.message;
    askError.classList.remove("hidden");
    document.getElementById("askResult").classList.add("hidden");
  } finally {
    askButton.disabled = false;
    askButton.textContent = "Ask";
  }
});

// ---------- permissions ----------

function selectDocument(documentId) {
  state.selectedDocId = documentId;
  renderAccessList();

  const { tenantId } = state.actingAs;
  const doc = state.documents.find((d) => d.id === documentId);

  document.getElementById("permEmpty").classList.add("hidden");
  document.getElementById("permDetail").classList.remove("hidden");
  document.getElementById("permDocTitle").textContent = doc.title;
  document.getElementById("permDocOwner").textContent =
    `Owner: ${principalName(tenantId, doc.ownerPrincipalId)} · status ${doc.status}`;
  document.getElementById("permError").classList.add("hidden");
  document.getElementById("permNote").classList.add("hidden");

  renderPermissionsTable();

  const select = document.getElementById("grantPrincipal");
  select.innerHTML = "";
  for (const p of state.principalsByTenant[tenantId] || []) {
    const opt = document.createElement("option");
    opt.value = p.id;
    opt.textContent = p.type === "GROUP" ? `${p.displayName} (group)` : p.displayName;
    select.appendChild(opt);
  }
}

function renderPermissionsTable() {
  const { tenantId } = state.actingAs;
  const perms = state.permsByDoc[state.selectedDocId] || [];
  const tbody = document.getElementById("permTableBody");
  tbody.innerHTML = "";

  if (!perms.length) {
    tbody.innerHTML = '<tr><td colspan="3" class="caption">No explicit grants — owner-only.</td></tr>';
    return;
  }
  for (const perm of perms) {
    const tr = document.createElement("tr");
    tr.innerHTML = `
      <td>${principalName(tenantId, perm.principalId)}</td>
      <td><span class="pill ${perm.accessLevel.toLowerCase()}">${perm.accessLevel}</span></td>
      <td><button class="revoke-btn">Revoke</button></td>
    `;
    tr.querySelector(".revoke-btn").addEventListener("click", () =>
      changePermission("DELETE", perm.principalId, null)
    );
    tbody.appendChild(tr);
  }
}

document.getElementById("grantBtn").addEventListener("click", () => {
  changePermission(
    "PUT",
    document.getElementById("grantPrincipal").value,
    document.getElementById("grantLevel").value
  );
});

async function changePermission(method, principalId, accessLevel) {
  const { tenantId } = state.actingAs;
  const documentId = state.selectedDocId;
  const errorEl = document.getElementById("permError");
  const noteEl = document.getElementById("permNote");
  errorEl.classList.add("hidden");

  try {
    await apiSend(
      method,
      `${CONFIG.identityBaseUrl}/api/tenants/${tenantId}/documents/${documentId}/permissions/${principalId}`,
      accessLevel ? { accessLevel } : undefined
    );

    state.permsByDoc[documentId] = await apiGet(
      `${CONFIG.identityBaseUrl}/api/tenants/${tenantId}/documents/${documentId}/permissions`
    );
    state.access = state.documents
      .map((doc) => ({ doc, ...computeAccess(doc) }))
      .sort((a, b) => (a.allowed === b.allowed ? a.doc.title.localeCompare(b.doc.title) : a.allowed ? -1 : 1));

    renderPermissionsTable();
    renderAccessList();

    noteEl.textContent =
      "Permission updated in Postgres. permission.changed published — the vector store's ACL metadata re-syncs via Kafka within a few seconds, then the next query reflects it.";
    noteEl.classList.remove("hidden");
  } catch (err) {
    errorEl.textContent = err.message;
    errorEl.classList.remove("hidden");
  }
}

// ---------- audit ----------

document.getElementById("refreshQueriesBtn").addEventListener("click", loadQueryHistory);

async function loadQueryHistory() {
  if (!state.actingAs) return;
  const { tenantId, principalId } = state.actingAs;
  const page = await apiGet(
    `${CONFIG.auditBaseUrl}/api/tenants/${tenantId}/audit/queries?principalId=${principalId}&size=20`
  );
  const tbody = document.getElementById("queryHistoryBody");
  tbody.innerHTML = "";

  if (!page.content.length) {
    tbody.innerHTML = '<tr><td colspan="3" class="caption">No queries recorded yet for this user.</td></tr>';
    return;
  }
  for (const entry of page.content) {
    const titles = (entry.payload.retrievedDocumentIds || [])
      .map((id) => {
        const doc = state.documents.find((d) => d.id === id);
        return doc ? doc.title : shortId(id);
      })
      .join(", ");
    const tr = document.createElement("tr");
    tr.innerHTML = `
      <td>${entry.payload.question}</td>
      <td>${titles || "<em>none</em>"}</td>
      <td>${fmtTime(entry.createdAt)}</td>
    `;
    tbody.appendChild(tr);
  }
}

function populateHistoryDocSelect() {
  const select = document.getElementById("historyDocSelect");
  select.innerHTML = "";
  for (const doc of [...state.documents].sort((a, b) => a.title.localeCompare(b.title))) {
    const opt = document.createElement("option");
    opt.value = doc.id;
    opt.textContent = doc.title;
    select.appendChild(opt);
  }
  if (select.options.length) loadPermissionHistory(select.value);
}

document.getElementById("historyDocSelect").addEventListener("change", (e) =>
  loadPermissionHistory(e.target.value)
);

async function loadPermissionHistory(documentId) {
  if (!state.actingAs || !documentId) return;
  const { tenantId } = state.actingAs;
  const page = await apiGet(
    `${CONFIG.auditBaseUrl}/api/tenants/${tenantId}/audit/permission-changes?documentId=${documentId}&size=20`
  );
  const tbody = document.getElementById("permHistoryBody");
  tbody.innerHTML = "";

  if (!page.content.length) {
    tbody.innerHTML = '<tr><td colspan="4" class="caption">No permission changes recorded for this document.</td></tr>';
    return;
  }
  for (const entry of page.content) {
    const tr = document.createElement("tr");
    if (entry.eventType === "DRIFT_DETECTED") {
      tr.innerHTML = `
        <td><em>reconciliation job</em></td>
        <td><span class="pill reconciled">DRIFT CORRECTED</span></td>
        <td>—</td>
        <td>${fmtTime(entry.createdAt)}</td>
      `;
    } else {
      const change = entry.payload.changeType || "—";
      const level = entry.payload.accessLevel;
      tr.innerHTML = `
        <td>${principalName(tenantId, entry.principalId)}</td>
        <td><span class="pill ${change.toLowerCase()}">${change}</span></td>
        <td>${level ? `<span class="pill ${level.toLowerCase()}">${level}</span>` : "—"}</td>
        <td>${fmtTime(entry.createdAt)}</td>
      `;
    }
    tbody.appendChild(tr);
  }
}

// ---------- boot ----------

bootstrap().catch((err) => {
  document.getElementById("identityName").textContent = "Cannot reach backend";
  document.getElementById("identityMeta").textContent =
    `${err.message} — are the services running? (see .claude/launch.json)`;
  console.error(err);
});

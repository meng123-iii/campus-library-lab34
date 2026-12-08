"use strict";

const byId = (id) => document.getElementById(id);
const catalog = byId("catalog");
const loans = byId("loans");
const dialog = byId("action-dialog");
const submit = byId("action-submit");
const cancel = byId("action-cancel");
const readerSelect = byId("reader-select");

let view;
let action;
let searchTimer;
let toastTimer;
let catalogRequest = 0;
let loanRequest = 0;
let busy = false;

async function api(path, data) {
  const options = data === undefined ? {} : {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(data),
  };
  const response = await fetch("/api/" + path, options);
  const json = await response.json().catch(() => ({}));
  if (!response.ok) {
    throw new Error(json.message || "服务暂不可用，请稍后重试。");
  }
  return json;
}

function element(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text;
  return node;
}

function status(text, tone = "") {
  return element("span", "pill " + tone, text);
}

function cellWith(...children) {
  const cell = element("td");
  cell.append(...children);
  return cell;
}

function actionCell(label, description, handler, disabled = false) {
  const button = element("button", "row-button", label);
  button.type = "button";
  button.setAttribute("aria-label", description);
  button.disabled = disabled;
  button.addEventListener("click", handler);
  const cell = cellWith(button);
  cell.className = "row-action";
  return cell;
}

function tableMessage(tbody, columns, message, retry) {
  const cell = element("td", "table-message", message);
  cell.colSpan = columns;
  if (retry) {
    const button = element("button", "row-button", "重试");
    button.type = "button";
    button.addEventListener("click", retry);
    cell.append(button);
  }
  const row = element("tr");
  row.append(cell);
  tbody.replaceChildren(row);
}

function renderBooks(books) {
  const tbody = byId("book-rows");
  if (!books.length) {
    tableMessage(tbody, 5, "没有符合条件的图书。");
    return;
  }
  const colors = { "计算机": "计", "人文社科": "史", "文学": "文", "自然科学": "理", "艺术设计": "艺" };
  const rows = books.map((book) => {
    const cover = element("span", "cover", colors[book.category] || "书");
    cover.dataset.tone = colors[book.category] || "书";
    cover.setAttribute("aria-hidden", "true");
    const info = element("span");
    info.append(element("strong", "cell-title", book.title), element("span", "cell-detail", book.author));
    const bookCell = element("div", "book-cell");
    bookCell.append(cover, info);
    const inStock = book.availableStock > 0;
    const row = element("tr");
    row.append(
      cellWith(bookCell),
      element("td", "", book.category),
      element("td", "stock", book.availableStock + " / " + book.totalStock + " 册"),
      cellWith(status(inStock ? "可借" : "已借完", inStock ? "" : "subtle")),
      actionCell("借阅", "借阅 " + book.title, () => openAction("borrow", book), !inStock),
    );
    return row;
  });
  tbody.replaceChildren(...rows);
}

function renderLoans(data) {
  const tbody = byId("loan-rows");
  if (!data.loans.length) {
    tableMessage(tbody, 6, "没有符合条件的借阅记录。");
    return;
  }
  const rows = data.loans.map((loan) => {
    const returned = Boolean(loan.returnedOn);
    const overdue = !returned && loan.dueOn < data.today;
    const statusCell = cellWith(status(
      returned ? "已归还" : overdue ? "已逾期" : "借阅中",
      returned ? "subtle" : overdue ? "overdue" : "",
    ));
    if (returned) statusCell.append(element("span", "cell-detail date", loan.returnedOn));
    const row = element("tr");
    row.append(
      cellWith(element("strong", "cell-title", loan.title)),
      cellWith(element("strong", "cell-title", loan.readerName), element("span", "cell-detail", loan.readerCode)),
      element("td", "date", loan.borrowedOn),
      element("td", "date", loan.dueOn),
      statusCell,
      returned ? element("td", "row-action", "—") :
        actionCell("归还", "归还 " + loan.title + "，" + loan.readerName, () => openAction("return", loan)),
    );
    return row;
  });
  tbody.replaceChildren(...rows);
}

async function loadCatalog() {
  const request = ++catalogRequest;
  const category = byId("category");
  const chosen = category.value;
  const params = new URLSearchParams({
    q: byId("query").value,
    category: chosen,
    available: byId("available").checked,
  });
  try {
    const data = await api("catalog?" + params.toString());
    if (request !== catalogRequest) return;
    category.replaceChildren(new Option("全部分类", ""), ...data.categories.map((value) => new Option(value, value)));
    category.value = data.categories.includes(chosen) ? chosen : "";
    byId("stat-titles").textContent = data.stats.titles;
    byId("stat-available").textContent = data.stats.available;
    byId("stat-borrowed").textContent = data.stats.borrowed;
    byId("catalog-count").textContent = data.books.length + " 种图书";
    renderBooks(data.books);
  } catch (error) {
    if (request !== catalogRequest) return;
    byId("catalog-count").textContent = "";
    tableMessage(byId("book-rows"), 5, "馆藏加载失败。 " + error.message, loadCatalog);
  }
}

async function loadLoans() {
  const request = ++loanRequest;
  try {
    const data = await api("loans?" + new URLSearchParams({ status: byId("loan-status").value }));
    if (request !== loanRequest) return;
    byId("loan-count").textContent = data.loans.length + " 条记录";
    renderLoans(data);
  } catch (error) {
    if (request !== loanRequest) return;
    byId("loan-count").textContent = "";
    tableMessage(byId("loan-rows"), 6, "记录加载失败。 " + error.message, loadLoans);
  }
}

function navigate() {
  view = location.hash === "#loans" ? "loans" : "catalog";
  catalog.hidden = view !== "catalog";
  loans.hidden = view !== "loans";
  byId("crumb").textContent = view === "catalog" ? "图书目录" : "借阅记录";
  document.querySelectorAll("[data-view]").forEach((link) => {
    if (link.dataset.view === view) link.setAttribute("aria-current", "page");
    else link.removeAttribute("aria-current");
  });
  if (view === "loans") loadLoans();
  else loadCatalog();
}

async function checkHealth() {
  const button = byId("health");
  const label = byId("health-label");
  button.disabled = true;
  try {
    const data = await api("health");
    button.dataset.status = "online";
    label.textContent = data.databaseVersion.toLowerCase().includes("opengauss") ? "openGauss 已连接" : "数据库已连接";
    button.title = data.databaseVersion + " · 点击重新检查";
  } catch {
    button.dataset.status = "offline";
    label.textContent = "数据库连接异常";
    button.title = "点击重新检查";
  } finally {
    button.disabled = false;
  }
}

function showError(message) {
  const error = byId("action-error");
  error.textContent = message;
  error.hidden = !message;
}

async function openAction(kind, record) {
  const current = { kind, record };
  action = current;
  const borrowing = kind === "borrow";
  byId("action-title").textContent = borrowing ? "登记借阅" : "确认归还";
  byId("action-description").textContent = borrowing
    ? "《" + record.title + "》 · 可借 " + record.availableStock + " 册，借期 14 天。"
    : "确认将 " + record.readerName + " 借阅的《" + record.title + "》归还入库。";
  byId("reader-field").hidden = !borrowing;
  readerSelect.disabled = true;
  readerSelect.replaceChildren(new Option("正在读取读者…", ""));
  submit.textContent = borrowing ? "确认借阅" : "确认归还";
  submit.disabled = borrowing;
  showError("");
  dialog.showModal();
  if (!borrowing) return;
  try {
    const readers = await api("readers");
    if (action !== current || !dialog.open) return;
    readerSelect.replaceChildren(
      new Option("请选择演示读者", ""),
      ...readers.map((reader) => new Option(reader.name + "  " + reader.code, reader.id)),
    );
    readerSelect.disabled = false;
    submit.disabled = false;
    readerSelect.focus();
  } catch (error) {
    if (action === current && dialog.open) showError("读者加载失败。 " + error.message + " 请关闭后重试。");
  }
}

function toast(message) {
  const node = byId("toast");
  node.textContent = message;
  node.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { node.hidden = true; }, 4500);
}

byId("action-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  if (busy || !action) return;
  busy = true;
  submit.disabled = true;
  cancel.disabled = true;
  showError("");
  try {
    const { kind, record } = action;
    if (kind === "borrow") {
      const receipt = await api("loans", { bookId: record.id, readerId: Number(readerSelect.value) });
      toast("借阅已登记，应还日为 " + receipt.date + "。");
    } else {
      await api("loans/" + record.id + "/return", {});
      toast("归还成功，库存已恢复。");
    }
    dialog.close();
    loadCatalog();
    if (view === "loans") loadLoans();
  } catch (error) {
    showError(error.message === "Failed to fetch" ? "连接已中断，请刷新记录确认操作结果。" : error.message);
    loadCatalog();
    if (view === "loans") loadLoans();
  } finally {
    busy = false;
    submit.disabled = false;
    cancel.disabled = false;
  }
});

cancel.addEventListener("click", () => dialog.close());
dialog.addEventListener("cancel", (event) => { if (busy) event.preventDefault(); });
byId("health").addEventListener("click", checkHealth);
byId("loan-status").addEventListener("change", loadLoans);

function filterCatalog(event) {
  event?.preventDefault();
  clearTimeout(searchTimer);
  loadCatalog();
}
byId("catalog-filters").addEventListener("submit", filterCatalog);
byId("category").addEventListener("change", filterCatalog);
byId("available").addEventListener("change", filterCatalog);
byId("query").addEventListener("input", () => {
  catalogRequest++;
  clearTimeout(searchTimer);
  searchTimer = setTimeout(loadCatalog, 180);
});

window.addEventListener("hashchange", navigate);
navigate();
if (view === "loans") loadCatalog();
checkHealth();

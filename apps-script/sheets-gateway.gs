/**
 * Sheets gateway — mirrors granted accounts' Firestore ledgers into this household sheet.
 *
 * The sheet is a READ-ONLY MIRROR. The app never reads or writes it — every account always uses
 * its own Firestore ledger (see CLAUDE.md "Architecture" / `AppContainer.kt`). This script is the
 * only thing that touches the sheet's data rows, replacing them wholesale on every sync:
 *   1. A time-based trigger runs syncFromFirestore() every 6 hours (set up once, see §4 below).
 *   2. The app's Settings -> Developer -> "Sync to sheet now" button calls doPost with
 *      { action: "sync" } to run the same sync immediately, for an authenticated granted account.
 * Editing the sheet by hand does nothing useful — the next sync overwrites the data rows.
 *
 * Setup (once per spreadsheet):
 *   1. Sheet -> Extensions -> Apps Script. Paste this file as Code.gs.
 *   2. Project Settings -> check "Show appsscript.json manifest file in editor", then replace its
 *      contents with apps-script/appsscript.json from this repo (declares the OAuth scopes below).
 *   3. Project Settings -> Script properties:
 *        SCHEMA              tracker_1 | tracker_2
 *        SHEET_TAB           tab the mirrored rows go in, e.g. Data Dump
 *        FIREBASE_API_KEY    the Firebase web API key (same as the app's FIREBASE_API_KEY)
 *        FIREBASE_PROJECT_ID the Firebase project id (same as the app's FIREBASE_PROJECT_ID)
 *        ALLOWED_UIDS        comma-separated Firebase uids whose ledgers get mirrored, and who
 *                             may trigger a manual sync from the app
 *      Use the same uids you granted in Firestore (users/{uid}/access/ledger). The script runs as
 *      you (Execute as "Me"), so your Google account needs read access to this Firebase project's
 *      Firestore (Owner/Editor already has it; otherwise grant "Cloud Datastore Viewer").
 *   4. Set up the timer once: run setUpSyncTrigger from the Apps Script editor (Run menu), approve
 *      the permissions prompt. It installs a 6-hourly trigger and replaces any older one.
 *   5. Deploy -> New deployment -> Web app: Execute as "Me", Who has access "Anyone".
 *      ("Anyone" only means the URL is reachable; every request is authenticated below.)
 *   6. Put the /exec URL in local.properties as <schema>.SHEETS_GATEWAY_URL.
 *   7. Share settings: remove "Anyone with the link" from the spreadsheet.
 *
 * Protocol: POST, body = JSON text { idToken, action }. Responses are JSON:
 *   { success: true, synced: <rows written>, at: <ISO timestamp> }   for action "sync"
 *   { success: false, error: "..." }                                 on any failure
 */

function doPost(e) {
  try {
    var req = JSON.parse((e && e.postData && e.postData.contents) || '{}');
    var caller = verifyCaller(req.idToken);
    if (!caller) return jsonOut({ success: false, error: 'Unauthorized' });

    if (req.action === 'sync') {
      return jsonOut(syncFromFirestore());
    }
    return jsonOut({ success: false, error: 'Unknown action' });
  } catch (err) {
    // Don't echo internals to the client; details are in the Executions log.
    console.error(err);
    return jsonOut({ success: false, error: 'Server error' });
  }
}

/** Plain GET (e.g. someone opening the URL) reveals nothing. */
function doGet() {
  return jsonOut({ success: false, error: 'Unauthorized' });
}

/**
 * Run once from the Apps Script editor (Run menu) to install the time-based sync trigger.
 * Safe to re-run: it removes any sync trigger this project already has first.
 */
function setUpSyncTrigger() {
  ScriptApp.getProjectTriggers().forEach(function (t) {
    if (t.getHandlerFunction() === 'syncFromFirestore') ScriptApp.deleteTrigger(t);
  });
  ScriptApp.newTrigger('syncFromFirestore').timeBased().everyHours(6).create();
}

/**
 * Validates the Firebase ID token server-side via Identity Toolkit (accounts:lookup rejects
 * forged/expired tokens) and checks the uid against ALLOWED_UIDS. Returns the uid or null.
 */
function verifyCaller(idToken) {
  if (!idToken || typeof idToken !== 'string') return null;
  var props = PropertiesService.getScriptProperties();
  var allowed = allowedUids(props);

  var resp = UrlFetchApp.fetch(
    'https://identitytoolkit.googleapis.com/v1/accounts:lookup?key=' + props.getProperty('FIREBASE_API_KEY'),
    { method: 'post', contentType: 'application/json', payload: JSON.stringify({ idToken: idToken }), muteHttpExceptions: true }
  );
  if (resp.getResponseCode() !== 200) return null;
  var users = JSON.parse(resp.getContentText()).users || [];
  var uid = users.length ? users[0].localId : null;
  return uid && allowed.indexOf(uid) >= 0 ? uid : null;
}

function allowedUids(props) {
  return (props.getProperty('ALLOWED_UIDS') || '').split(',')
    .map(function (s) { return s.trim(); })
    .filter(function (s) { return s; });
}

/**
 * Pulls every allow-listed account's `users/{uid}/transactions` from Firestore, maps each row to
 * this schema's columns, sorts by date and replaces the sheet's data rows wholesale (header kept).
 * Called by the 6-hourly trigger and by doPost's "sync" action alike.
 */
function syncFromFirestore() {
  var props = PropertiesService.getScriptProperties();
  var sheet = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(props.getProperty('SHEET_TAB'));
  if (!sheet) throw new Error('Ledger tab not found');

  var schema = props.getProperty('SCHEMA');
  var projectId = props.getProperty('FIREBASE_PROJECT_ID');
  var toRow = schema === 'tracker_2' ? tracker2Row : tracker1Row;

  var rows = [];
  allowedUids(props).forEach(function (uid) {
    fetchTransactions(projectId, uid).forEach(function (doc) {
      var row = toRow(docFields(doc));
      if (row) rows.push(row);
    });
  });
  // ISO "YYYY-MM-DD" sorts correctly as plain strings; column A is always the date in both schemas.
  rows.sort(function (a, b) { return a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0; });

  var lastRow = sheet.getLastRow();
  if (lastRow > 1) sheet.getRange(2, 1, lastRow - 1, sheet.getLastColumn()).clearContent();
  if (rows.length > 0) sheet.getRange(2, 1, rows.length, rows[0].length).setValues(rows);

  var at = new Date().toISOString();
  sheet.getRange(1, 1).setNote('Last synced from Firestore: ' + at);
  return { success: true, synced: rows.length, at: at };
}

/** One account's transactions via the Firestore REST API, paginated. Runs as the script owner. */
function fetchTransactions(projectId, uid) {
  var docs = [];
  var pageToken = null;
  do {
    var url = 'https://firestore.googleapis.com/v1/projects/' + projectId +
      '/databases/(default)/documents/users/' + encodeURIComponent(uid) + '/transactions?pageSize=300' +
      (pageToken ? '&pageToken=' + encodeURIComponent(pageToken) : '');
    var resp = UrlFetchApp.fetch(url, {
      method: 'get',
      headers: { Authorization: 'Bearer ' + ScriptApp.getOAuthToken() },
      muteHttpExceptions: true,
    });
    if (resp.getResponseCode() !== 200) {
      console.error('fetchTransactions failed for ' + uid, resp.getContentText());
      break;
    }
    var body = JSON.parse(resp.getContentText());
    docs = docs.concat(body.documents || []);
    pageToken = body.nextPageToken || null;
  } while (pageToken);
  return docs;
}

/** Firestore REST documents nest typed values under `fields`; flattens to plain JS values. */
function docFields(doc) {
  var out = {};
  var fields = doc.fields || {};
  for (var key in fields) {
    var v = fields[key];
    if ('stringValue' in v) out[key] = v.stringValue;
    else if ('doubleValue' in v) out[key] = v.doubleValue;
    else if ('integerValue' in v) out[key] = Number(v.integerValue);
    else if ('booleanValue' in v) out[key] = v.booleanValue;
  }
  return out;
}

/** tracker_1: Date | Description | Inflow | Outflow | Category | Mode | Paid | Remarks */
function tracker1Row(r) {
  if (!r.date || !r.description) return null;
  return [
    safeText(r.date),
    safeText(r.description),
    typeof r.inflow === 'number' && r.inflow > 0 ? r.inflow : '',
    typeof r.outflow === 'number' && r.outflow > 0 ? r.outflow : '',
    safeText(r.category),
    safeText(r.modeOfPayment),
    r.isPaid === true ? 'TRUE' : 'FALSE',
    ''
  ];
}

/** tracker_2: Date | Description | Amount (signed, "₱") | Credit Card | c/o */
function tracker2Row(r) {
  if (!r.date || !r.description) return null;
  var outflow = typeof r.outflow === 'number' ? r.outflow : 0;
  var inflow = typeof r.inflow === 'number' ? r.inflow : 0;
  var amt = outflow > 0 ? outflow : -inflow;
  if (amt === 0) return null;
  return [
    safeText(r.date),
    safeText(r.description),
    safeText((amt < 0 ? '-₱' : '₱') + Math.abs(amt).toLocaleString('en-US')),
    safeText(r.modeOfPayment),
    safeText(r.category)
  ];
}

/**
 * Neutralizes spreadsheet formula injection: a value starting with = + - @ (or a control char)
 * is prefixed with an apostrophe so Sheets stores it as text. Also clamps length.
 */
function safeText(v) {
  var s = (v == null) ? '' : String(v);
  if (s.length > 1000) s = s.substring(0, 1000);
  if (/^[=+\-@\t\r\n]/.test(s)) s = "'" + s;
  return s;
}

function jsonOut(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj)).setMimeType(ContentService.MimeType.JSON);
}

/**
 * TypeScript contract for DZHZ Plugin v3 (`type: "js"`, `runtime: "js-v1"`).
 *
 * All plugins execute inside a zero-DOM, zero-network, isolated JS VM context.
 * The host communicates strictly through the injected globals and exported lifecycle hooks below.
 */

export interface HostMeta {
  readonly pluginId: string;
  readonly hostVersionCode: number;
  readonly platform: string;
  readonly isDarkTheme: boolean;
  readonly primaryColor: number;
}

/**
 * Canonical capability identifiers (88 across 14 groups) accepted by
 * `__host_has_capability`, `__host_invoke`, `requiredCapabilities`, and `optionalCapabilities`.
 *
 * Notes:
 * - `cap.back_handler` aliases `"core.ui"`.
 * - `cap.screen_guard` is reserved.
 */
export type PluginCapabilityId =
  // Group 1 (6)
  | "core.ui"
  | "core.meta"
  | "core.pkg_file"
  | "core.i18n"
  | "core.campus_time"
  | "core.theme_skin"
  // Group 2 (6)
  | "cap.nav_page"
  | "cap.nav_plugin"
  | "cap.campus_browser"
  | "cap.webvpn_url"
  | "cap.bundled_guide"
  | "cap.home_shortcut"
  // Group 3 (4)
  | "cap.feedback"
  | "cap.haptic"
  | "cap.screen_ux"
  | "cap.dialog_sheet"
  // Group 4 (4)
  | "cap.storage"
  | "cap.secure_storage"
  | "cap.blob_cache"
  | "cap.state_backup"
  // Group 5 (6)
  | "cap.codec"
  | "cap.barcode"
  | "cap.crypto"
  | "cap.pinyin_search"
  | "cap.html_parse"
  | "cap.markdown"
  // Group 6 (6)
  | "cap.http"
  | "cap.bg_download"
  | "cap.cas_site"
  | "cap.network_status"
  | "cap.http_wifi_bind"
  | "cap.wifi_info"
  // Group 7 (5)
  | "cap.file_pick"
  | "cap.file_export"
  | "cap.pdf_read"
  | "cap.image_ops"
  | "cap.archive_read"
  // Group 8 (4)
  | "cap.clipboard"
  | "cap.share"
  | "cap.external_link"
  | "cap.dialer"
  // Group 9 (5)
  | "cap.reminder"
  | "cap.focus_quiet"
  | "cap.calendar_draft"
  | "cap.self_todo"
  | "cap.custom_schedule_draft"
  // Group 10 (9)
  | "cap.school_tool"
  | "cap.user_profile"
  | "cap.academic_calendar"
  | "cap.academic_schedule"
  | "cap.academic_exams"
  | "cap.academic_courses"
  | "cap.academic_grades"
  | "cap.academic_degree"
  | "cap.academic_attendance"
  // Group 11 (6)
  | "cap.lms_read"
  | "cap.zyxf_read"
  | "cap.textbook_catalog"
  | "cap.reader_extension"
  | "cap.reader_page_grant"
  | "cap.judge_read"
  // Group 12 (12)
  | "cap.campus_card"
  | "cap.campus_library"
  | "cap.campus_empty_room"
  | "cap.campus_venue"
  | "cap.campus_bus"
  | "cap.campus_map"
  | "cap.campus_weather"
  | "cap.campus_notices"
  | "cap.campus_directory"
  | "cap.campus_sports"
  | "cap.campus_activity"
  | "cap.campus_coupons"
  // Group 13 (5)
  | "cap.community_read"
  | "cap.bulletin_read"
  | "cap.agent_tool"
  | "cap.agent_handoff"
  | "cap.qr_scan_pick"
  // Group 14 (2)
  | "cap.offline_ocr"
  | "cap.offline_speech"
  // Extended (within existing 14 groups) (8)
  | "cap.dzpz_read"
  | "cap.iclassface_read"
  | "cap.ebook_shelf"
  | "cap.term_stats"
  | "cap.ywtb_portal"
  | "cap.inbox_read"
  | "cap.schedule_match"
  | "cap.widget_slot";

declare global {
  /** Immutable host metadata snapshot for the loaded plugin instance. */
  const __host_meta: HostMeta;

  /** Synchronously checks whether the user granted `cap` on the current device. */
  function __host_has_capability(cap: PluginCapabilityId | string): boolean;

  /**
   * Asynchronously invokes a host capability method.
   * Returns a JSON-encoded result envelope string (e.g. `{"ok":true,...}` or `{"ok":false,"error":"..."}`).
   */
  function __host_invoke(
    cap: PluginCapabilityId | string,
    method: string,
    argsJson: string,
  ): Promise<string>;

  /**
   * Requests a coalesced re-render (16 ms window) for `sessionId`.
   * Pass the latest `seq` incorporated into the plugin state so stale renders are discarded.
   */
  function __host_invalidate(sessionId: string, appliedSeq: number): void;
}

export type PluginLifecycleEvent = "start" | "resume" | "pause" | "stop" | "destroy";

/**
 * Required and optional exports of a `plugin.mjs` bundle (`runtime: "js-v1"`).
 */
export interface DzhzPluginModule {
  openPage(pageId: string, sessionId: string): void | Promise<void>;

  /** Returns a JSON-serialized {@link UiNode} tree for `sessionId`. */
  render(sessionId: string): string | Promise<string>;

  /**
   * Handles a UI action with monotonic input sequence `seq`.
   * Return an updated serialized {@link UiNode} JSON string directly, or `null`/`void`
   * when calling `__host_invalidate(sessionId, seq)` asynchronously.
   */
  onAction(
    sessionId: string,
    seq: number,
    actionId: string,
    value: string | null,
  ): string | null | void | Promise<string | null | void>;

  onBack?(sessionId: string): boolean | Promise<boolean>;

  onLifecycle?(sessionId: string, event: PluginLifecycleEvent): void | Promise<void>;

  executeTool?(name: string, argsJson: string): string | Promise<string>;

  onReminderElapsed?(endsAtMs: number): void | Promise<void>;
}

/* -------------------------------------------------------------------------- */
/*                               UiNode Enums                                 */
/* -------------------------------------------------------------------------- */

export type UiTextStyle = "display" | "title" | "section" | "body" | "caption";
export type UiTextColor = "default" | "secondary" | "primary" | "success" | "warning" | "error";
export type UiAlign = "start" | "center" | "end";
export type UiButtonStyle = "filled" | "tonal" | "plain";
export type UiBadgeTone = "neutral" | "accent" | "warning";

export interface UiTextSpan {
  text: string;
  color?: UiTextColor | null;
  argb?: number | null;
  bold?: boolean;
  italic?: boolean;
  underline?: boolean;
  strikeThrough?: boolean;
  actionId?: string;
}

export interface UiOption {
  key: string;
  label: string;
}

/* -------------------------------------------------------------------------- */
/*                      Existing 25 UiNode JSON Types                         */
/* -------------------------------------------------------------------------- */

export interface UiColumnNode {
  type: "column";
  children: UiNode[];
  spacingDp?: number;
  alignment?: UiAlign;
}

export interface UiRowNode {
  type: "row";
  children: UiNode[];
  spacingDp?: number;
  horizontal?: UiAlign;
  vertical?: UiAlign;
}

export interface UiFillWidthNode {
  type: "fill_width";
  child: UiNode;
}

export interface UiTextNode {
  type: "text";
  text: string;
  style?: UiTextStyle;
  secondary?: boolean;
  maxLines?: number;
  color?: UiTextColor | null;
  argb?: number | null;
  bold?: boolean;
  italic?: boolean;
  underline?: boolean;
  strikeThrough?: boolean;
  actionId?: string;
}

export interface UiRichTextNode {
  type: "rich_text";
  spans: UiTextSpan[];
  style?: UiTextStyle;
}

export interface UiCardNode {
  type: "card";
  child: UiNode;
  actionId?: string;
  paddingDp?: number;
}

export interface UiButtonNode {
  type: "button";
  label: string;
  actionId: string;
  style?: UiButtonStyle;
  enabled?: boolean;
  fillWidth?: boolean;
}

export interface UiSwitchNode {
  type: "switch";
  label: string;
  checked: boolean;
  actionId: string;
  summary?: string;
  enabled?: boolean;
}

export interface UiKeyValueNode {
  type: "key_value";
  label: string;
  value: string;
  secondary?: boolean;
}

export interface UiProgressNode {
  type: "progress";
  value: number;
  label?: string;
}

export interface UiGridNode {
  type: "grid";
  columns: number;
  children: UiNode[];
}

export interface UiWeightNode {
  type: "weight";
  weight: number;
  child: UiNode;
}

export interface UiScrollRowNode {
  type: "scroll_row";
  children: UiNode[];
  spacingDp?: number;
}

export interface UiFlowRowNode {
  type: "flow_row";
  children: UiNode[];
  spacingDp?: number;
}

export interface UiBadgeNode {
  type: "badge";
  text: string;
  tone?: UiBadgeTone;
}

export interface UiListItemNode {
  type: "list_item";
  title: string;
  subtitle?: string;
  trailing?: string;
  actionId?: string;
}

export interface UiFieldNode {
  type: "field";
  label: string;
  value: string;
  actionId: string;
  hint?: string;
}

export interface UiImageNode {
  type: "image";
  url: string;
  heightDp?: number;
}

export interface UiIconNode {
  type: "icon";
  name: string;
  sizeDp?: number;
}

export interface UiIconButtonNode {
  type: "icon_button";
  name: string;
  actionId: string;
  enabled?: boolean;
  sizeDp?: number;
  description?: string;
}

export interface UiSelectNode {
  type: "select";
  label: string;
  value: string;
  options: UiOption[];
  actionId: string;
  summary?: string;
}

export interface UiDividerNode {
  type: "divider";
}

export interface UiSpacerNode {
  type: "spacer";
  heightDp?: number;
}

export interface UiLoadingNode {
  type: "loading";
  text?: string;
}

export interface UiEmptyNode {
  type: "empty";
  title: string;
  subtitle?: string;
}

/* -------------------------------------------------------------------------- */
/*                        6 New v3 UiNode JSON Types                          */
/* -------------------------------------------------------------------------- */

export interface UiCountdownNode {
  type: "countdown";
  endsAtMs: number;
  durationMs: number;
  pausedRemainingMs?: number | null;
  label?: string;
  countUp?: boolean;
  showProgress?: boolean;
  dueActionId?: string;
}

export interface UiDebouncedFieldNode {
  type: "debounced_field";
  label: string;
  value: string;
  actionId: string;
  hint?: string;
  debounceMs?: number;
  submitActionId?: string;
  secret?: boolean;
  multiline?: boolean;
}

export interface UiCollapsibleNode {
  type: "collapsible";
  title: string;
  child: UiNode;
  summary?: string;
  expandedByDefault?: boolean;
}

export interface UiConfirmActionNode {
  type: "confirm_action";
  child: UiNode;
  actionId: string;
  title: string;
  message?: string;
  confirmLabel?: string;
  destructive?: boolean;
}

export interface UiKeyedNode {
  type: "keyed";
  key: string;
  child: UiNode;
}

export interface UiSliderNode {
  type: "slider";
  label: string;
  value: number;
  min?: number;
  max?: number;
  step?: number;
  actionId: string;
  unit?: string;
  enabled?: boolean;
}

/** Complete discriminated union of all 31 supported v3 UiNode JSON objects. */
export type UiNode =
  | UiColumnNode
  | UiRowNode
  | UiFillWidthNode
  | UiTextNode
  | UiRichTextNode
  | UiCardNode
  | UiButtonNode
  | UiSwitchNode
  | UiKeyValueNode
  | UiProgressNode
  | UiGridNode
  | UiWeightNode
  | UiScrollRowNode
  | UiFlowRowNode
  | UiBadgeNode
  | UiListItemNode
  | UiFieldNode
  | UiImageNode
  | UiIconNode
  | UiIconButtonNode
  | UiSelectNode
  | UiDividerNode
  | UiSpacerNode
  | UiLoadingNode
  | UiEmptyNode
  | UiCountdownNode
  | UiDebouncedFieldNode
  | UiCollapsibleNode
  | UiConfirmActionNode
  | UiKeyedNode
  | UiSliderNode;

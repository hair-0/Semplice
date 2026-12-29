/** Semplice plug-in API 1.0.0. All bridge calls are asynchronous. */
declare namespace Semplice {
  type Permission = "network" | "storage" | "player" | "library" | "lyrics" | "downloads" | "ai" | "statistics" | "events";
  type JSONValue = string | number | boolean | null | JSONValue[] | {[key: string]: JSONValue};
  type Data = Record<string, JSONValue>;
  type Result<T> = T | Promise<T>;
  interface Manifest {
    id: string; name: string; nameEn?: string; version: string; author: string;
    description: string; descriptionEn?: string; apiVersion: "1.0.0" | "^1.0.0";
    entry?: string; icon?: string; capabilities: string[]; permissions: Permission[];
    domains?: string[]; dependencies?: Record<string, string>;
  }
  interface Track {
    id: string; title: string; artist: string; album: string; durationMs: number;
    year?: number; trackNumber?: number; hasCover?: boolean;
    /** Short-lived reference to what the user reviewed. Pass it back only to the matching proposal. */
    previewId?: string;
  }
  type LyricProposal = {id: string; previewId?: string; text: string; translation?: string; writeBack?: boolean} |
    {id: string; previewId: string; translations: string[]; writeBack?: boolean};
  interface LyricReceipt {
    id: string; rows: number; location: "app" | "app+sidecar";
    sidecarIssue?: "ACCESS" | "AMBIGUOUS" | "BACKUP" | "UNREADABLE" | "WRITE";
    message?: string;
  }
  interface Media {
    providerId: string; sourceId: string; trackId: string; title: string; artist: string;
    album: string; durationMs: number; part: number; sourceUrl: string; artwork?: string;
  }
  interface Input {
    lang: "zh" | "en"; query: string; track?: Track; task?: string;
    /** Optional host capabilities. Always handle permission refusal and revocation. */
    features?: {
      /** Available since player 1.0.2. */
      statsSummary?: boolean;
      /** Date ranges and period comparisons since player 1.0.2. */
      statsPeriods?: boolean;
      /** Library permission required. Missing lyrics also requires lyrics permission. */
      filterMissing?: boolean;
      /** Since 1.0.2. A lyrics preview also requires the lyrics grant. */
      editPreviews?: boolean;
      /** Get the original text and provide one translation per original row. */
      lyricRows?: boolean;
      /** Request a verified storage receipt instead of the legacy boolean. */
      lyricReceipts?: boolean;
    };
    /** JSON passed back from the selected row or action. */
    data: Record<string, any>; fields: Record<string, string>; selected?: string[];
  }
  interface Action {
    title: string; method: string; data?: Data; kind?: "primary";
    /** Same-group actions form a single tab strip. */
    group?: string; selected?: boolean;
  }
  interface ChartPoint {
    label: string; value: number; detail?: string; failed?: number; unknown?: boolean;
  }
  interface Chart {
    kind: "bar" | "line" | "ring" | "calendar"; title: string;
    points: ChartPoint[]; controls?: Action[];
  }
  interface Metric {label: string; value: string}
  interface Row {
    title: string; subtitle?: string; image?: string; method?: string; data?: Data;
    bar?: number; actions?: Action[]; selectable?: string;
    /** Plugin-managed tri-state row. Use with method, without selectable. */
    checkState?: "none" | "some" | "all";
  }
  interface Field {key: string; label: string; value: string; secret?: boolean}
  interface Page {
    title?: string; query?: string; rows?: Row[]; fields?: Field[]; actions?: Action[]; message?: string;
    toolbar?: Action[]; hint?: string; metrics?: Metric[]; charts?: Chart[];
    searchData?: Data; queryValue?: string;
    /** Change the scope when a new search should start a different selection. */
    selectionScope?: string;
    /** Consecutive pages in the same nonempty group replace the previous page. */
    selectionGroup?: string;
    track?: {id: string; title: string; subtitle?: string; action?: Action};
    /** Consecutive replace pages preserve scroll without pushing history. */
    replace?: boolean;
  }
  interface AudioRequest {sourceId: string; trackId: string}
  type Audio = {urls: string[]; referer?: string} | {buffered: true; referer?: string};
  interface Plugin {
    home(input: Input): Result<Page>;
    search?(input: Input): Result<Page>;
    tracks?(input: {sourceId: string}): Result<Media[]>;
    resolveAudio?(input: AudioRequest): Result<Audio>;
    [customMethod: string]: ((input: any) => Result<unknown>) | undefined;
  }
  interface Request {
    /** HTTPS only. Declare each domain in the manifest. */
    url: string; method?: "GET" | "POST" | "HEAD"; headers?: Record<string, string>;
    body?: string; bodyBase64?: string; base64?: boolean;
  }
  interface Response {status: number; headers: Record<string, string>; body: string}
  interface Metadata {id: string; previewId?: string; title?: string; artist?: string; album?: string; year?: number;
    trackNumber?: number; artwork?: string; writeBack?: boolean}
  interface Usage {
    model: string; task: string; calls: number; success: boolean; tokens: number;
    durationMs: number; cost?: number; date: string;
  }
  type SummaryPeriod =
    | {period?: "rolling"; days: 0 | 1 | 7 | 30 | 90 | 365}
    | {period: "week" | "month" | "year"; days?: number}
    | {period: "custom"; from: string; to: string; days?: number};
  type SummaryQuery = SummaryPeriod & {offset?: number} & (
    {kind: "listening"; mode: "artist" | "album" | "title" | "date"; metric: "durationMs" | "plays"} |
    {kind: "ai"; mode: "model" | "task"; metric: "calls" | "tokens" | "cost"}
  );
  interface StatBucket {
    label?: string; id?: string; durationMs: number; plays: number; calls: number; failures: number;
    tokens: number; cost: number; unknown: number;
  }
  interface Comparison {from: string; to: string; total: StatBucket}
  interface Summary {
    /** Local dates use YYYY-MM-DD. A streak is the longest active run in the selected period. */
    from?: string; to?: string; today?: string; activeDays?: number; streak?: number;
    previous?: Comparison; yearAgo?: Comparison; issues?: Array<{name: string; count: number}>;
    total: StatBucket; tracks: number; timeline: StatBucket[]; calendar: StatBucket[];
    shares: StatBucket[]; other: number; rows: StatBucket[]; more: boolean;
  }
  interface History {id: string; title: string; detail: string; time: number; localTime?: string}
  interface Budget {budget: number; prices: string}
  interface Host {
    player: {
      current(): Promise<Track | null>;
      /** v1.0.2-beta. This acknowledges the request before playback begins. */
      play(input: Media & {receipt: true}): Promise<boolean | {state: "REQUESTED"}>;
      play(input: {id: string} | Media): Promise<boolean>;
    };
    library: {
      list(input?: {query?: string; limit?: number; offset?: number}): Promise<Track[]>;
      /** The returned offset is the next library position, including skipped items. */
      filterMissing(input: {missing: "metadata" | "lyrics"; query?: string; limit?: number; offset?: number}):
        Promise<{items: Track[]; offset: number; total: number}>;
      get(input: {id: string; preview?: "tags" | "artwork" | "lyrics"}): Promise<Track>;
      propose(input: Metadata & {receipt: true}): Promise<boolean | {changed: boolean; location: "app" | "file"}>;
      propose(input: Metadata): Promise<boolean>;
      portrait(input: {artist: string; artwork: string; credit?: string}): Promise<boolean>;
    };
    lyrics: {
      get(input: {id: string}): Promise<string>;
      get(input: {id: string; format: "sourceRows"}): Promise<string[]>;
      propose(input: LyricProposal & {receipt: true}): Promise<LyricReceipt>;
      propose(input: LyricProposal & {receipt?: false}): Promise<boolean>;
    };
    network: {
      request(input: Request): Promise<Response>;
      wait(input: {ms: number}): Promise<null>;
    };
    downloads: {
      /** v1.0.2-beta returns the queue state. Older hosts return a boolean. */
      add(input: Media & {receipt: true}): Promise<boolean | {state: "QUEUED" | "ACTIVE" | "SAVED"}>;
      add(input: Media): Promise<boolean>;
      /** Available only in resolveAudio, using an output opened by the host. */
      append(input: {base64: string; total?: number}): Promise<number>;
    };
    storage: {
      get(input: {key: string}): Promise<JSONValue>;
      /** Use null to remove a value. */
      set(input: {key: string; value: JSONValue}): Promise<boolean>;
    };
    ai: {
      configure(): Promise<boolean>;
      generate(input: {task: string; prompt: string}): Promise<string>;
      transcribe(input: {id: string}): Promise<string>;
    };
    statistics: {
      /** Since player 1.0.2. Check input.features?.statsSummary on older hosts. */
      summary(input: SummaryQuery): Promise<Summary>;
      listening(input?: {days?: number}): Promise<Array<Track & {plays: number; date: string}>>;
      ai(input?: {days?: number}): Promise<Usage[]>;
      history(): Promise<History[]>;
      configure(input?: Budget): Promise<Budget>;
      undo(input: {id: string}): Promise<boolean>;
    };
    ui: {
      message(input: {message: string}): Promise<null>;
      open(input: {url: string}): Promise<null>;
    };
    events: {
      /** Requires both events and player permissions. */
      current(): Promise<Track | null>;
      progress(input: {message: string}): Promise<null>;
      plugins(): Promise<string[]>;
    };
  }
}
declare const semplice: Semplice.Host;
declare function definePlugin(plugin: Semplice.Plugin): void;

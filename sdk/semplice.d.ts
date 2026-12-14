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
  }
  interface Media {
    providerId: string; sourceId: string; trackId: string; title: string; artist: string;
    album: string; durationMs: number; part: number; sourceUrl: string; artwork?: string;
  }
  interface Input {
    lang: "zh" | "en"; query: string; track?: Track; task?: string;
    /** JSON passed back from the selected row or action. */
    data: Record<string, any>; fields: Record<string, string>; selected?: string[];
  }
  interface Action {title: string; method: string; data?: Data}
  interface Row {
    title: string; subtitle?: string; image?: string; method?: string; data?: Data;
    bar?: number; actions?: Action[]; selectable?: string;
  }
  interface Field {key: string; label: string; value: string; secret?: boolean}
  interface Page {
    title?: string; query?: string; rows?: Row[]; fields?: Field[]; actions?: Action[]; message?: string;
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
  interface Metadata {id: string; title?: string; artist?: string; album?: string; year?: number;
    trackNumber?: number; artwork?: string; writeBack?: boolean}
  interface Usage {
    model: string; task: string; calls: number; success: boolean; tokens: number;
    durationMs: number; cost?: number; date: string;
  }
  interface History {id: string; title: string; detail: string; time: number}
  interface Budget {budget: number; prices: string}
  interface Host {
    player: {
      current(): Promise<Track | null>;
      play(input: {id: string} | Media): Promise<boolean>;
    };
    library: {
      list(input?: {query?: string; limit?: number; offset?: number}): Promise<Track[]>;
      get(input: {id: string}): Promise<Track>;
      playlist(input: {name: string; ids: string[]}): Promise<boolean>;
      propose(input: Metadata): Promise<boolean>;
      portrait(input: {artist: string; artwork: string; credit?: string}): Promise<boolean>;
    };
    lyrics: {
      get(input: {id: string}): Promise<string>;
      propose(input: {id: string; text: string; translation?: string; writeBack?: boolean}): Promise<boolean>;
    };
    network: {
      request(input: Request): Promise<Response>;
      wait(input: {ms: number}): Promise<null>;
    };
    downloads: {
      add(input: Media): Promise<boolean>;
      /** Available only in resolveAudio, using an output opened by the host. */
      append(input: {base64: string}): Promise<number>;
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

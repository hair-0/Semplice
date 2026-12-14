// @semplice {"id":"example.local-music-inspector","name":"曲目检查器","nameEn":"Local Music Inspector","version":"1.0.0","author":"Semplice SDK","description":"在本机查询曲目、专辑和时长。","descriptionEn":"Read track details without network access.","apiVersion":"^1.0.0","capabilities":["explore"],"permissions":["library"]}
/// <reference path="../semplice.d.ts" />
/** @param {Semplice.Input} input */
async function browse(input) {
  const zh = input.lang === "zh";
  const offset = (input.data && input.data.offset) || 0;
  const query = (input.data && input.data.filter) || input.query || "";
  const tracks = await semplice.library.list({query, offset, limit: 20});
  /** @type {Semplice.Row[]} */
  const rows = tracks.map(t => ({
    title: t.title,
    subtitle: [t.artist, t.album].filter(Boolean).join(" · "),
    method: "details", data: {id: t.id}
  }));
  if (tracks.length === 20) rows.push({
    title: zh ? "下一页" : "Next page",
    method: "home", data: {offset: offset + 20, filter: query}
  });
  if (!rows.length) rows.push({title: zh ? "没有符合条件的本地曲目" : "No matching local tracks"});
  return {title: zh ? "曲目检查器" : "Local Music Inspector", query: zh ? "搜索歌曲" : "Find a track", rows};
}
definePlugin({
  home: browse,
  search: input => browse({...input, data: {}}),
  async details({lang, data}) {
    const zh = lang === "zh";
    const track = await semplice.library.get({id: data.id}).catch(() => null);
    if (!track) return {message: zh ? "歌曲已移除" : "Track removed"};
    const seconds = Math.floor(track.durationMs / 1000);
    return {title: track.title, rows: [
      {title: zh ? "艺术家" : "Artist", subtitle: track.artist || "—"},
      {title: zh ? "专辑" : "Album", subtitle: track.album || "—"},
      {title: zh ? "时长" : "Duration", subtitle: Math.floor(seconds / 60) + ":" + String(seconds % 60).padStart(2, "0")}
    ]};
  }
});

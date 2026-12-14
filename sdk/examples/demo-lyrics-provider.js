// @semplice {"id":"example.demo-lyrics-provider","name":"歌词演示","nameEn":"Demo Lyrics Provider","version":"1.0.0","author":"Semplice SDK","description":"用原创示例歌词演示搜索、预览与确认。","descriptionEn":"Search and preview original sample lyrics before confirmation.","apiVersion":"^1.0.0","capabilities":["explore","lyrics"],"permissions":["library","lyrics"]}
/// <reference path="../semplice.d.ts" />
const samples = [
  {title: "海风 · Sea Breeze", text: "[00:00.00]海风掀开半页信笺\n[00:04.00]潮声送来一个夏天"},
  {title: "夜航 · Night Ferry", text: "[00:00.00]Lanterns drift across the bay\n[00:04.00]The last boat folds the light away"}
];
/** @param {Semplice.Input} input */
function results({lang, query}) {
  const zh = lang === "zh";
  const rows = samples.filter(s => s.title.toLowerCase().includes((query || "").toLowerCase()))
    .map(s => ({title: s.title, method: "preview", data: {sample: s.title}}));
  return {title: zh ? "示例歌词" : "Sample lyrics", query: zh ? "搜索海风或夜航" : "Search Sea or Night", rows};
}
definePlugin({
  home: results,
  search: results,
  preview({lang, data}) {
    const match = samples.find(s => s.title === data.sample);
    if (!match) return {message: lang === "zh" ? "找不到歌词" : "Lyrics unavailable"};
    return {
      title: match.title,
      rows: match.text.split("\n").map(title => ({title})),
      actions: [{title: lang === "zh" ? "选择测试曲目" : "Choose a test track", method: "choose", data}]
    };
  },
  async choose({lang, data}) {
    const tracks = await semplice.library.list({query: "", offset: 0, limit: 20});
    /** @type {Semplice.Row[]} */
    const rows = tracks.map(t => ({title: t.title, subtitle: t.artist, method: "propose",
      data: {id: t.id, sample: data.sample}}));
    if (!rows.length) rows.push({title: lang === "zh" ? "请先添加测试曲目" : "Add a test track first"});
    return {title: lang === "zh" ? "仅用于测试曲目" : "Test tracks only", rows};
  },
  async propose({lang, data}) {
    const match = samples.find(s => s.title === data.sample);
    if (!match) return {message: lang === "zh" ? "找不到歌词" : "Lyrics unavailable"};
    await semplice.lyrics.propose({id: data.id, text: match.text});
    return {message: lang === "zh" ? "请核对曲目和歌词" : "Review the track and lyrics"};
  }
});

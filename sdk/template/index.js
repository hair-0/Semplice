/// <reference path="../semplice.d.ts" />
definePlugin({
  async home({lang}) {
    const zh = lang === "zh";
    const text = await semplice.storage.get({key: "greeting"});
    return {
      title: zh ? "我的插件" : "My plug-in",
      fields: [{key: "text", label: zh ? "问候语" : "Greeting", value: String(text || "")}],
      actions: [{title: zh ? "保存" : "Save", method: "save"}]
    };
  },
  async save({fields, lang}) {
    await semplice.storage.set({key: "greeting", value: fields.text});
    return {message: lang === "zh" ? "已保存" : "Saved"};
  }
});

// @semplice {"id":"example.hello-semplice","name":"你好，Semplice","nameEn":"Hello Semplice","version":"1.0.0","author":"Semplice SDK","description":"离线演示页面和按钮。","descriptionEn":"Try a local page and a button.","apiVersion":"^1.0.0","capabilities":["explore"],"permissions":[]}
/// <reference path="../semplice.d.ts" />
definePlugin({
  home({lang}) {
    const zh = lang === "zh";
    return {
      title: zh ? "你好，Semplice" : "Hello Semplice",
      rows: [{title: zh ? "我的第一个插件" : "My first plugin",
              subtitle: zh ? "离线运行 · 无需任何权限" : "Offline · No permissions"}],
      actions: [{title: zh ? "点我试试" : "Say hello", method: "hello"}]
    };
  },
  hello({lang}) {
    return {message: lang === "zh" ? "插件运行成功！" : "Your plugin is working!"};
  }
});

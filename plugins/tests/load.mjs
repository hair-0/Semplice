import {readFileSync} from "node:fs";
import vm from "node:vm";

export function load(id, services={}) {
  let plugin;
  const values=new Map();
  const options={
    storage:{
      async get({key}) { return values.get(key) ?? null; },
      async set({key,value}) { values.set(key,structuredClone(value)); }
    },
    network:{async request(req){throw Error("Unexpected network request for "+req.url);}},
    ...services
  };
  const context = {
    definePlugin(p) { if(plugin) throw Error("Duplicate registration"); plugin=p; },
    TextEncoder,TextDecoder,atob,btoa,semplice:options
  };
  const source=readFileSync(new URL("../extensions/"+id+"/index.js",import.meta.url),"utf8");
  vm.runInNewContext(source,context,{filename:id+".js",timeout:2000});
  if (typeof plugin?.home!=="function") throw Error("Missing home()");
  return {plugin,context,values};
}
export const json = obj => ({status:200,body:JSON.stringify(obj)});

export type ContactKind='leads'|'customers';
export type ContactDirectoryFilter={query?:string;tag?:string;stage?:string;segment?:string};

export function contactDirectoryPath(kind:ContactKind,page:number,filters:ContactDirectoryFilter={}):string{
  const search=new URLSearchParams({page:String(Math.max(0,Math.floor(page))),size:'25'});
  let filtered=false;
  const permitted=kind==='leads'?['query','tag','stage'] as const:['query','tag','segment'] as const;
  for(const key of permitted){
    const value=filters[key]?.trim();
    if(value){search.set(key,value);filtered=true;}
  }
  return '/api/'+kind+(filtered?'/filtered':'')+'?'+search.toString();
}

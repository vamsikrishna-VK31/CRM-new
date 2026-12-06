const namespace='crm-new-ui:';
export function readPreference(key:string):string|null{
 try{return localStorage.getItem(namespace+key);}catch{return null;}
}
export function writePreference(key:string,value:string){
 try{localStorage.setItem(namespace+key,value);}catch{/* The workspace still works when storage is disabled. */}
}

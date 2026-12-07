import {DestroyRef, Injectable, inject} from '@angular/core';
import {HttpClient, HttpErrorResponse} from '@angular/common/http';
import {Observable, defer, firstValueFrom, from, timeout} from 'rxjs';

export type PermissionGrants = Readonly<Partial<Record<string,'READ'|'WRITE'>>>;
export interface CustomRoleProfile {name:string;enabled:boolean;permissions:PermissionGrants}
export interface SessionInfo {token:string;role:string;username:string;expiresIn:number;customRole?:CustomRoleProfile}
const marker={headers:{'X-CRM-Session-Request':'1'}};
const LOCK='crm-new:auth-session';

@Injectable({providedIn:'root'})
export class SessionClient {
 private readonly http=inject(HttpClient);
 private readonly destroy=inject(DestroyRef);
 private timer?:ReturnType<typeof setTimeout>;
 private refreshTask?:Promise<void>;
 private currentUntil=0;
 private generation=0;
 private observer?:(s:SessionInfo|null)=>void;
 private channel?:BroadcastChannel;
 private readonly onVisible=()=>{
  if(document.visibilityState==='visible'&&this.currentUntil>0&&this.currentUntil-Date.now()<60_000){
   void this.refresh();
  }
 };

 connect(onSession:(s:SessionInfo|null)=>void,onReady:()=>void):void{
  this.observer=onSession;
  document.addEventListener('visibilitychange',this.onVisible);
  if(typeof BroadcastChannel!=='undefined'){
   this.channel=new BroadcastChannel(LOCK);
   this.channel.onmessage=event=>{if(event.data==='signed-out')this.clear(true);};
  }
  this.destroy.onDestroy(()=>{
   this.clear(false);
   this.channel?.close();
   document.removeEventListener('visibilitychange',this.onVisible);
  });
  void this.refresh().finally(onReady);
 }

 login(username:string,password:string,code?:string):Observable<SessionInfo>{
  return defer(()=>{
   this.clear(false);
   const version=this.generation;
   return from(this.lock(()=>firstValueFrom(this.http.post<SessionInfo>('/api/auth/login',{username,password,...(code?{code}:{})}).pipe(timeout(12_000))))
    .then(info=>{
     if(version!==this.generation)throw new Error('Sign-in was superseded');
     this.schedule(info);
     return info;
    }));
  });
 }

 logout():Observable<void>{
  return defer(()=>{
   this.clear(true);
   this.channel?.postMessage('signed-out');
   return from(this.lock(()=>firstValueFrom(this.http.post<void>('/api/auth/logout',{},marker).pipe(timeout(8_000)))));
  });
 }

 private refresh():Promise<void>{
  if(this.refreshTask)return this.refreshTask;
  const version=this.generation;
  this.refreshTask=this.lock(async ()=>{
   if(version!==this.generation)return;
   return firstValueFrom(this.http.post<SessionInfo>('/api/auth/refresh',{},marker).pipe(timeout(7_000)));
  }).then(info=>{
   if(version!==this.generation||!info)return;
   this.schedule(info);
   this.observer?.(info);
  }).catch((error:unknown)=>{
   if(version!==this.generation)return;
   const status=error instanceof HttpErrorResponse?error.status:0;
   if(status===409){
    this.timer=setTimeout(()=>void this.refresh(),1000);
   }else if(status===401||status===403||this.currentUntil<=Date.now()){
    this.clear(true);
   }else{
    this.timer=setTimeout(()=>void this.refresh(),5000);
   }
  }).finally(()=>{this.refreshTask=undefined;});
  return this.refreshTask;
 }

 private schedule(info:SessionInfo):void{
  clearTimeout(this.timer);
  const seconds=Math.max(1,info.expiresIn);
  this.currentUntil=Date.now()+seconds*1000;
  if(seconds>1)this.timer=setTimeout(()=>void this.refresh(),Math.max(1,seconds-60)*1000);
 }

 private clear(notify:boolean):void{
  ++this.generation;
  clearTimeout(this.timer);
  this.currentUntil=0;
  if(notify)this.observer?.(null);
 }

 private lock<T>(operation:()=>Promise<T>):Promise<T>{
  if(typeof navigator!=='undefined'&&navigator.locks) return navigator.locks.request(LOCK,()=>operation());
  return operation();
 }
}

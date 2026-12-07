import {ChangeDetectionStrategy,Component,DestroyRef,effect,inject,input,signal,untracked} from '@angular/core';
import {HttpClient,HttpHeaders} from '@angular/common/http';
import {DatePipe} from '@angular/common';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';

const channels=['NOTE','CALL','EMAIL','MEETING'] as const;
type Channel=typeof channels[number];
type Note={id:number;channel:Channel;body:string;recordedAt:string;recordedBy:string};
type Page={entries:Note[];page:number;size:number;hasNext:boolean};

@Component({
 selector:'crm-contact-work',standalone:true,imports:[FormsModule,DatePipe,MatButtonModule],changeDetection:ChangeDetectionStrategy.OnPush,
 styles:[`
  .contact-work{display:grid;gap:1rem}
  .contact-work section{border-top:1px solid var(--line);padding-top:.85rem}
  .contact-work form{display:grid;gap:.45rem;margin:.6rem 0}
  .tags{padding:0;margin:.45rem 0;list-style:none;display:flex;flex-wrap:wrap;gap:.4rem}
  .tags li{display:flex;gap:.1rem;align-items:center;border:1px solid var(--line);border-radius:2rem;padding-left:.55rem}
  .tags button{padding:0 .5rem;min-width:0}
  .tag-form{grid-template-columns:minmax(8rem,1fr) auto;align-items:end}
  .note-form button{justify-self:start}
  .notes{padding:0;list-style:none;display:grid;gap:.4rem;margin:.6rem 0 0}
  .notes li{border:1px solid var(--line);border-radius:.65rem;padding:.6rem;background:var(--canvas)}
  .notes p{margin:.3rem 0 0;overflow-wrap:anywhere;white-space:pre-wrap}
  .notes small,.hint{color:var(--muted)}
  .quiet:empty{display:none}
 `],
 template:`
  <div class="contact-work">
   <p class="quiet" role="status">{{status()}}</p>
   @if(error()){<p class="error" role="alert">{{error()}}</p>}
   <section aria-label="Contact tags">
    <h2>Tags</h2>
    @if(tags().length){<ul class="tags">@for(t of tags();track t){<li>{{t}}@if(editable()){<button mat-button type="button" [disabled]="tagBusy()" (click)="remove(t)" [attr.aria-label]="'Remove tag '+t">×</button>}</li>}</ul>}
    @else if(!tagLoading()){<p class="hint">No tags yet.</p>}
    @if(editable()){<form class="tag-form" (ngSubmit)="add()">
     <label>New tag<input name="tag" [(ngModel)]="draftTag" required maxlength="40"></label>
     <button mat-button type="submit" [disabled]="tagBusy()||tagLoading()">Add tag</button>
    </form>}
   </section>
   <section aria-label="Communication timeline">
    <h2>Communications</h2>
    @if(editable()){<p class="hint">Record a note, call, email or meeting. This does not send a message or an invitation.</p>
    <form class="note-form" (ngSubmit)="append()">
     <label>Channel<select name="channel" [(ngModel)]="draftChannel">@for(c of channels;track c){<option [value]="c">{{title(c)}}</option>}</select></label>
     <label>Communication note<textarea name="note" rows="3" [(ngModel)]="draftNote" required maxlength="2000"></textarea></label>
     <button mat-flat-button type="submit" [disabled]="noteBusy()||noteLoading()">Record communication</button>
    </form>}
    @if(noteLoading()){<p class="hint" role="status">Loading communication history…</p>}
    @if(notes();as page){
      @if(page.entries.length){<ol class="notes">@for(n of page.entries;track n.id){<li><strong>{{title(n.channel)}}</strong> <small>{{n.recordedAt|date:'d MMM yyyy, h:mm a':'+0530'}} IST · {{n.recordedBy}}</small><p>{{n.body}}</p></li>}</ol>}
      @else {<p class="hint">No communications logged yet.</p>}
      @if(page.page||page.hasNext){<div class="pager">
       <button mat-button type="button" (click)="loadNotes(page.page-1)" [disabled]="!page.page||noteLoading()">Previous</button>
       <span>Page {{page.page+1}}</span>
       <button mat-button type="button" (click)="loadNotes(page.page+1)" [disabled]="!page.hasNext||noteLoading()">Next</button>
      </div>}
    }
   </section>
  </div>
 `
})
export class ContactWorkComponent {
 readonly token=input.required<string>();
 readonly editable=input(true);
 readonly kind=input.required<'leads'|'customers'>();
 readonly contactId=input.required<number>();
 readonly channels=channels;
 readonly tags=signal<string[]>([]);
 readonly notes=signal<Page|null>(null);
 readonly tagLoading=signal(false);
 readonly tagBusy=signal(false);
 readonly noteLoading=signal(false);
 readonly noteBusy=signal(false);
 readonly status=signal('');
 readonly error=signal('');
 draftNote='';draftTag='';draftChannel:Channel='NOTE';
 private readonly http=inject(HttpClient);
 private readonly destroyRef=inject(DestroyRef);
 private scope=0;
 private noteEpoch=0;

 constructor(){effect(()=>{
  const key=[this.token(),this.kind(),this.contactId()];
  if(!key[0]||!key[2])return;
  untracked(()=>{this.scope++;this.error.set('');this.status.set('');this.tags.set([]);this.notes.set(null);
    this.tagBusy.set(false);this.noteBusy.set(false);this.draftNote='';this.draftTag='';
    this.loadNotes(0);this.loadTags();});
 });}
 title(value:string){return value[0]+value.slice(1).toLowerCase();}
 private headers(){return new HttpHeaders({Authorization:'Bearer '+this.token()});}
 private endpoint(){return '/api/'+this.kind()+'/'+this.contactId();}
 private watch<T>(request:import('rxjs').Observable<T>){return request.pipe(takeUntilDestroyed(this.destroyRef));}
 private fail(value:string){this.error.set(value);}
 private loadTags(){
  const scope=this.scope;this.tagLoading.set(true);
  this.watch(this.http.get<string[]>(this.endpoint()+'/tags',{headers:this.headers()})).subscribe({
   next:result=>{if(scope!==this.scope)return;this.tags.set(result);this.tagLoading.set(false);},
   error:()=>{if(scope!==this.scope)return;this.tagLoading.set(false);this.fail('Unable to load tags.');}
  });
 }
 loadNotes(page:number){
  if(page<0)return;
  const scope=this.scope,epoch=++this.noteEpoch;this.noteLoading.set(true);
  this.watch(this.http.get<Page>(this.endpoint()+'/communications?page='+page,{headers:this.headers()})).subscribe({
   next:result=>{if(scope!==this.scope||epoch!==this.noteEpoch)return;this.notes.set(result);this.noteLoading.set(false);},
   error:()=>{if(scope!==this.scope||epoch!==this.noteEpoch)return;this.noteLoading.set(false);this.fail('Unable to load communications.');}
  });
 }
 add(){
  const tag=this.draftTag.trim();
  if(!tag||this.tagBusy())return;
  const scope=this.scope;this.error.set('');this.tagBusy.set(true);
  this.watch(this.http.post<string[]>(this.endpoint()+'/tags',{tag},{headers:this.headers()})).subscribe({
   next:result=>{if(scope!==this.scope)return;this.tags.set(result);this.draftTag='';this.tagBusy.set(false);this.status.set('Tag saved.');},
   error:()=>{if(scope!==this.scope)return;this.tagBusy.set(false);this.fail('Tag not saved. Use up to 40 letters, numbers, spaces, underscores or hyphens, starting with a letter or number.');}
  });
 }
 remove(tag:string){
  if(this.tagBusy())return;
  const scope=this.scope;this.error.set('');this.tagBusy.set(true);
  this.watch(this.http.delete(this.endpoint()+'/tags/'+encodeURIComponent(tag),{headers:this.headers()})).subscribe({
   next:()=>{if(scope!==this.scope)return;this.tags.update(items=>items.filter(t=>t!==tag));this.tagBusy.set(false);this.status.set('Tag removed.');},
   error:()=>{if(scope!==this.scope)return;this.tagBusy.set(false);this.fail('Unable to remove tag.');}
  });
 }
 append(){
  const body=this.draftNote.trim();
  if(!body||this.noteBusy())return;
  const scope=this.scope;this.error.set('');this.noteBusy.set(true);
  this.watch(this.http.post<Note>(this.endpoint()+'/communications',{body,channel:this.draftChannel},{headers:this.headers()})).subscribe({
   next:()=>{if(scope!==this.scope)return;this.draftNote='';this.noteBusy.set(false);this.status.set('Communication recorded.');this.loadNotes(0);},
   error:()=>{if(scope!==this.scope)return;this.noteBusy.set(false);this.fail('Unable to record communication.');}
  });
 }
}

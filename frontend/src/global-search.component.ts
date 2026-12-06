import {A11yModule} from '@angular/cdk/a11y';
import {HttpClient, HttpHeaders, HttpParams} from '@angular/common/http';
import {ChangeDetectionStrategy, Component, DestroyRef, Input, inject, output, signal} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {Subject, catchError, map, of, switchMap, timer} from 'rxjs';

type Match={id:number;kind:string;workspace:string;label:string;description:string|null};
type SearchReply={results:Match[];perWorkspaceLimit:number};
type SearchCommand={query:string;debounce:boolean};
type State={results:Match[];count:number;attempted:boolean;error:string};

@Component({
 selector:'crm-global-search',
 imports:[A11yModule,FormsModule,MatButtonModule],
 changeDetection:ChangeDetectionStrategy.OnPush,
 styles:[`
  :host{display:inline-flex}
  .global-search-trigger{white-space:nowrap}
  .global-search-trigger span:first-child{font-size:1.1rem}
  .global-search-overlay{position:fixed;inset:0;z-index:2000;display:grid;justify-items:center;align-items:start;
    background:#02061780; padding:clamp(1rem,12vh,7rem) 1rem 1rem;}
  .global-search-panel{width:min(100%,43rem);max-height:calc(100dvh - clamp(1rem,12vh,7rem) - 1rem);overflow:auto;overscroll-behavior:contain;
    background:var(--surface,#fff);color:var(--ink,#0f172a);border:1px solid var(--line,#dbe4ef);
    border-radius:1.125rem;padding:1rem 1.2rem;box-shadow:0 24px 55px #02061766;}
  .global-search-panel header,.global-search-form{display:flex;justify-content:space-between;gap:.8rem;align-items:center}
  .global-search-panel h2{margin:.3rem 0 .75rem;font-size:1.18rem}
  .global-search-form label{flex:1;min-width:0}
  .global-search-caption{margin:.5rem 0;color:var(--muted,#475569);font-size:.875rem}
  .global-search-items{list-style:none;margin:1rem 0;padding:0}
  .global-search-items li+li{border-top:1px solid var(--line,#dbe4ef)}
  .global-search-match{background:transparent;color:inherit;display:flex;justify-content:space-between;text-align:left;gap:1rem;
    width:100%;padding:.75rem .55rem;border:0;border-radius:.45rem;font:inherit;cursor:pointer;text-wrap:pretty}
  .global-search-match strong{overflow-wrap:anywhere}
  .global-search-match:hover,.global-search-match:focus-visible{background:var(--accent-soft,#edf2fb)}
  .global-search-info{display:block;margin-top:.2rem;color:var(--muted,#475569);font-size:.85rem;overflow-wrap:anywhere}
  .global-search-route{white-space:nowrap;color:var(--accent,#2563eb);font-size:.78rem;padding-top:.15rem}
  .global-search-panel .error{color:var(--danger,#b91c1c)}
  .global-search-form label{display:grid;gap:.35rem;font-size:.82rem;font-weight:650}
  .global-search-form input{border:1px solid var(--line,#dbe4ef);border-radius:.55rem;padding:.65rem;background:var(--canvas,#f8fafc);color:var(--ink,#0f172a);width:100%}
  @media(max-width:550px){
    .global-search-trigger span:last-child{display:none}
    .global-search-match{display:block}
    .global-search-route{display:block;white-space:normal;margin-top:.2rem}
  }
 `],
 template:`
   <button mat-button class="global-search-trigger" type="button" aria-label="Search workspace"
     aria-haspopup="dialog" [attr.aria-expanded]="visible()" (click)="open()"><span aria-hidden="true">⌕</span> <span>Search</span></button>
   @if(visible()){
    <div class="global-search-overlay" (click)="dismissOnBackdrop($event)">
     <section class="global-search-panel" role="dialog" aria-modal="true" aria-labelledby="global-search-title"
       cdkTrapFocus [cdkTrapFocusAutoCapture]="true" (keydown.escape)="escape($event)">
      <header><h2 id="global-search-title">Search CRM</h2><button type="button" mat-button (click)="close()">Close</button></header>
      <form class="global-search-form" role="search" (ngSubmit)="submit()">
       <label>Find a record<input type="search" name="query" maxlength="80" [ngModel]="query()"
        (ngModelChange)="change($event)" cdkFocusInitial autocomplete="off" placeholder="Name, company, SKU, or reference"></label>
       <button type="submit" mat-flat-button [disabled]="query().trim().length<2">Search</button>
      </form>
      <p class="global-search-caption">Searches records you can access. Results open the related workspace.</p>
      @if(loading()){<p role="status">Searching…</p>}
      @else if(state().error){<p role="alert" class="error">{{state().error}}</p>}
      @else if(state().attempted){
        @if(state().results.length){
          <p role="status">{{state().results.length}} matches shown. Up to {{state().count}} per type.</p>
          <ul class="global-search-items" aria-label="Search results">
            @for(m of state().results;track m.kind+'-'+m.id){
              <li><button class="global-search-match" type="button" (click)="choose(m)">
                <span><strong>{{m.label}}</strong>@if(m.description){<span class="global-search-info">{{m.description}}</span>}</span>
                <span class="global-search-route">Open {{m.workspace}} workspace <span aria-hidden="true">↗</span></span>
              </button></li>
            }
          </ul>
        } @else { <p role="status">No matching records.</p> }
      }
     </section>
    </div>
   }
 `,
})
export class GlobalSearchComponent {
 @Input({required:true}) token='';
 readonly openWorkspace=output<string>();
 readonly visible=signal(false);
 readonly query=signal('');
 readonly loading=signal(false);
 readonly state=signal<State>({results:[],count:0,attempted:false,error:''});
 private commands=new Subject<SearchCommand>();
 private http=inject(HttpClient);
 private destroyRef=inject(DestroyRef);

 constructor(){
   this.commands.pipe(
     switchMap(({query,debounce})=>{
       const q=query.trim();
       if([...q].length<2){this.loading.set(false);return of(this.empty());}
       this.loading.set(true);
       this.state.set(this.empty());
       return timer(debounce?275:0).pipe(
         switchMap(()=>this.http.get<SearchReply>('/api/search',{
           headers:new HttpHeaders({Authorization:'Bearer '+this.token}),params:new HttpParams().set('q',q),
         })),
         map(r=>({results:r.results,count:r.perWorkspaceLimit,attempted:true,error:''})),
         catchError(e=>of({...this.empty(),error:e.status===400?'Enter 2 to 80 searchable characters.':'Search is unavailable. Try again.'})),
       );
     }),
     takeUntilDestroyed(this.destroyRef),
   ).subscribe(value=>{this.loading.set(false);this.state.set(value);});
 }
 open(){this.visible.set(true);}
 close(){this.visible.set(false);this.query.set('');this.commands.next({query:'',debounce:false});}
 escape(e:Event){e.stopPropagation();this.close();}
 dismissOnBackdrop(e:MouseEvent){if(e.currentTarget===e.target)this.close();}
 change(value:string){this.query.set(value);this.commands.next({query:value,debounce:true});}
 submit(){this.commands.next({query:this.query(),debounce:false});}
 choose(match:Match){this.close();this.openWorkspace.emit(match.workspace);}
 private empty():State{return {results:[],count:0,attempted:false,error:''};}
}

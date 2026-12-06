import {Component, DestroyRef, ElementRef, HostListener, inject, input, output, signal, viewChild} from '@angular/core';
import {HttpClient, HttpErrorResponse, HttpHeaders} from '@angular/common/http';
import {CurrencyPipe} from '@angular/common';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {Subscription} from 'rxjs';
import {WorkspaceIcon} from './workspace-icon';

type Match = {
  id: number; name: string; sku: string; barcode: string | null; category: string | null;
  brand: string | null; unitPrice: number; stockQuantity: number; stockStatus: string; active: boolean;
  trackingMode: 'NONE' | 'LOT' | 'SERIAL'; matchedOn: Array<'SKU' | 'BARCODE'>;
};

@Component({
  selector:'crm-product-lookup',
  imports:[CurrencyPipe, FormsModule, MatButtonModule, WorkspaceIcon],
  template:`
    <section class="panel product-lookup" aria-labelledby="product-lookup-title">
      <header class="lookup-header">
        <span class="lookup-icon"><crm-workspace-icon name="tracking"/></span>
        <div><h2 id="product-lookup-title">Barcode or SKU lookup</h2><p id="product-lookup-hint">Scan with your camera, use a keyboard-style scanner, or type the exact code.</p></div>
      </header>
      <form (ngSubmit)="lookup()" class="lookup-form">
        <label><span>Barcode or SKU</span>
          <input type="search" name="code" aria-describedby="product-lookup-hint" maxlength="80" autocomplete="off"
            autocapitalize="off" spellcheck="false" [ngModel]="code()" (ngModelChange)="setCode($event)" (keydown.enter)="submitOnEnter($event)">
        </label>
        <button mat-flat-button type="submit" [disabled]="!code().trim()">Find product</button>
        @if(code()||searched()){
          <button mat-button type="button" (click)="clear()">Clear</button>
        }
        <button mat-stroked-button type="button" [disabled]="scanning()" (click)="startCamera()">Scan with camera</button>
      </form>
      <video #scanVideo class="scan-video" [hidden]="!scanning()" muted playsinline aria-label="Live barcode camera preview"></video>
      @if(scanning()){
        <div class="scan-status"><p role="status">Point the camera at one barcode. Video stays on this device.</p>
          <button mat-button type="button" (click)="stopCamera()">Stop camera</button>
        </div>
      }
      @if(cameraStatus()){<p class="lookup-status" role="status">{{cameraStatus()}}</p>}
      @if(loading()){
        <p role="status" class="muted">Looking up product…</p>
      }@else if(error()){
        <p role="alert" class="error">{{error()}}</p>
      }@else if(searched()){
        @if(matches().length===0){<p class="muted lookup-status" role="status">No product matches this exact code.</p>}
        @else{
          <p class="lookup-status muted" role="status">{{matches().length===1?'1 exact match':'2 products share this code as different identifiers. Check the details before choosing one.'}}</p>
          <div class="lookup-results">
            @for(match of matches();track match.id){
              <article class="lookup-match">
                <header><h3>{{match.name}}</h3><span class="status">{{match.active?label(match.stockStatus):'Inactive'}}</span></header>
                <dl>
                  <div><dt>Product ID</dt><dd>{{match.id}}</dd></div>
                  <div><dt>SKU</dt><dd>{{match.sku}}</dd></div>
                  <div><dt>Barcode</dt><dd>{{match.barcode||'Not set'}}</dd></div>
                  <div><dt>Matched by</dt><dd>{{match.matchedOn.join(' and ')}}</dd></div>
                  <div><dt>Available stock</dt><dd>{{match.stockQuantity}}</dd></div>
                  <div><dt>Unit price</dt><dd>{{match.unitPrice | currency:'INR'}}</dd></div>
                  <div><dt>Tracking</dt><dd>{{match.trackingMode==='NONE'?'Untracked':label(match.trackingMode)}}</dd></div>
                  @if(match.category){<div><dt>Category</dt><dd>{{match.category}}</dd></div>}
                  @if(match.brand){<div><dt>Brand</dt><dd>{{match.brand}}</dd></div>}
                </dl>
                @if(inventory()){<button mat-stroked-button type="button" (click)="movementFilter.emit(match.id)">Show stock movements</button>}
              </article>
            }
          </div>
        }
      }
    </section>
  `,
  styles:[`
    .product-lookup{margin-bottom:14px}
    .lookup-header{display:flex;align-items:flex-start;gap:10px;margin-bottom:10px}
    .lookup-header p,.lookup-status{font-size:.78rem;color:var(--muted);margin-top:3px}
    .lookup-icon{display:grid;place-items:center;width:35px;height:35px;flex:none;background:var(--accent-soft);color:var(--accent);border-radius:9px;font-size:1.05rem}
    .lookup-form{display:flex;flex-wrap:wrap;align-items:end;gap:7px}
    .lookup-form label{flex:1 1 180px;max-width:330px;min-width:0;display:grid;gap:4px;font-size:.76rem;font-weight:650}
    .lookup-form input{min-width:0;border:1px solid var(--line);border-radius:8px;background:var(--canvas);color:var(--ink);padding:7px 9px;min-height:39px;font:inherit}
    .scan-video{display:block;width:min(100%,26rem);margin-top:.8rem;max-height:17rem;object-fit:contain;border-radius:.6rem;background:#0f172a}
    .scan-video[hidden]{display:none}
    .scan-status{display:flex;align-items:center;flex-wrap:wrap;gap:.6rem;margin-top:.3rem;color:var(--muted);font-size:.8rem}
    .lookup-results{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(240px,100%),1fr));gap:8px;margin-top:8px}
    .lookup-match{min-width:0;border:1px solid var(--line);border-radius:9px;padding:10px;background:var(--canvas)}
    .lookup-match header{display:flex;justify-content:space-between;align-items:start;gap:8px}
    .lookup-match h3{font-size:.95rem;font-weight:750;overflow-wrap:anywhere}
    .lookup-match dl{display:grid;grid-template-columns:repeat(auto-fit,minmax(92px,1fr));gap:5px 8px;margin-block:9px}
    .lookup-match dt{font-size:.69rem;color:var(--muted)}
    .lookup-match dd{margin:0;font-size:.79rem;font-weight:620;overflow-wrap:anywhere}
  `]
})
export class ProductLookupComponent {
  readonly token = input.required<string>();
  readonly inventory = input(false);
  readonly movementFilter = output<number>();
  readonly clearMovementFilter = output<void>();
  readonly code = signal('');
  readonly matches = signal<Match[]>([]);
  readonly searched = signal(false);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly scanning=signal(false);
  readonly cameraStatus=signal('');
  private readonly preview=viewChild.required<ElementRef<HTMLVideoElement>>('scanVideo');
  private stream?:MediaStream;
  private scanSession=0;
  private frameTimer?:number;
  private readonly http = inject(HttpClient);
  private readonly destroy = inject(DestroyRef);
  private request?: Subscription;

  constructor(){
    this.destroy.onDestroy(()=>this.releaseCamera(false));
  }

  @HostListener('document:visibilitychange')
  onVisibilityChange(){
    if(document.hidden&&this.scanning())this.stopCamera();
  }

  async startCamera(){
    if(this.scanning())return;
    this.cameraStatus.set('');
    if(!window.isSecureContext||!navigator.mediaDevices?.getUserMedia){
      this.cameraStatus.set('Camera scanning needs a supported browser on HTTPS. You can still type or scan the code with a keyboard-style scanner.');
      return;
    }
    const session=++this.scanSession;
    this.scanning.set(true);
    try{
      const stream=await navigator.mediaDevices.getUserMedia({audio:false,video:{
        facingMode:{ideal:'environment'},width:{ideal:1280},height:{ideal:720}
      }});
      if(this.scanSession!==session){stream.getTracks().forEach(t=>t.stop());return;}
      this.stream=stream;
      const video=this.preview().nativeElement;
      video.srcObject=stream;
      await video.play();
      if(this.scanSession!==session)return;
      const {createBarcodeFrameDecoder}=await import('./barcode-frame-decoder');
      if(this.scanSession!==session)return;
      const decode=createBarcodeFrameDecoder(), maxTime=Date.now()+60_000;
      const check=()=>{
        if(this.scanSession!==session)return;
        if(Date.now()>=maxTime){
          this.stopCamera();
          this.cameraStatus.set('No barcode detected. Try again in better light, or enter the code manually.');
          return;
        }
        let result:string|null;
        try{result=decode(video);}
        catch{
          this.stopCamera();
          this.cameraStatus.set('The camera feed stopped. Try again or enter the code manually.');
          return;
        }
        const value=result?.trim();
        if(value && value.length<=80 && !/[\x00-\x1f\x7f]/.test(value)){
          this.stopCamera();
          this.setCode(value);
          this.cameraStatus.set('Code scanned. Checking for a matching product.');
          this.lookup();
        }else this.frameTimer=window.setTimeout(check,190);
      };
      check();
    }catch(e){
      if(this.scanSession!==session)return;
      this.stopCamera();
      this.cameraStatus.set(e instanceof DOMException && e.name==='NotAllowedError'
        ?'Camera access was not allowed. Enter the code manually or enable camera access in this browser.'
        :'Camera scanning is unavailable. Enter the code manually or try a different camera.');
    }
  }

  stopCamera(){this.releaseCamera(true);}
  private releaseCamera(updatePreview:boolean){
    this.scanSession++;
    if(this.frameTimer!==undefined)window.clearTimeout(this.frameTimer);
    this.frameTimer=undefined;
    this.stream?.getTracks().forEach(t=>t.stop());
    this.stream=undefined;
    this.scanning.set(false);
    if(updatePreview){
      const video=this.preview().nativeElement;
      video.pause();video.srcObject=null;
    }
  }

  setCode(value: string) {
    if(value === this.code())return;
    this.code.set(value);this.resetResults();
  }
  submitOnEnter(event:Event){
    if(!(event instanceof KeyboardEvent)||event.isComposing)return;
    event.preventDefault();
    if(!event.repeat&&this.code().trim())this.lookup();
  }
  lookup() {
    const code=this.code().trim();
    this.resetResults();
    if(!code || code.length>80) {
      this.error.set('Enter an exact SKU or barcode of up to 80 characters.');return;
    }
    this.loading.set(true);
    this.request=this.http.get<{matches:Match[]}>('/api/products/lookup',{
      params:{code},headers:new HttpHeaders({Authorization:'Bearer '+this.token()})
    }).pipe(takeUntilDestroyed(this.destroy)).subscribe({
      next:reply=>{this.matches.set(reply.matches);this.searched.set(true);this.loading.set(false);},
      error:(e:HttpErrorResponse)=>{
        this.loading.set(false);
        this.error.set(e.status===400?'That code cannot be looked up. Verify the characters and try again.':e.status===401?'Your session ended. Sign in again.':'Product lookup is unavailable. Try again.');
      }
    });
  }
  clear(){this.stopCamera();this.cameraStatus.set('');this.code.set('');this.resetResults();this.clearMovementFilter.emit();}
  private resetResults(){this.request?.unsubscribe();this.matches.set([]);this.searched.set(false);this.loading.set(false);this.error.set('');}
  label(value:string){return value.toLowerCase().replaceAll('_',' ');}
}

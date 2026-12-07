import {ChangeDetectionStrategy, Component, DestroyRef, ElementRef, effect, inject, input, signal, untracked, viewChild} from '@angular/core';
import {HttpClient, HttpHeaders} from '@angular/common/http';
import {MatButtonModule} from '@angular/material/button';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';

export const leadStages = ['NEW', 'CONTACTED', 'QUALIFIED', 'PROPOSAL_SENT', 'NEGOTIATION', 'WON', 'LOST'] as const;
type Stage = typeof leadStages[number];
type Card = {
  id: number; version: number; name: string; company?: string; stage: Stage;
  assignee?: string; priority?: string; followUp?: string;
};
type Lane = {stage: Stage; total: number; records: Card[]};

@Component({
  selector: 'crm-lead-board',
  standalone: true,
  imports: [MatButtonModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: [`
    :host{display:block;min-width:0}
    .board-heading{display:flex;align-items:center;justify-content:space-between;gap:.75rem;flex-wrap:wrap;margin-bottom:1rem}
    .board-heading h2{margin:0 0 .25rem}
    .board-heading p,.muted{color:var(--muted);margin:0}
    .lanes{display:grid;grid-auto-flow:column;grid-auto-columns:minmax(14rem,1fr);gap:.8rem;overflow-x:auto;align-items:start;
      padding:.25rem .2rem .8rem;scroll-snap-type:x proximity}
    .lane{padding:.8rem;border:1px solid var(--line);border-radius:.9rem;background:var(--canvas);min-width:0;scroll-snap-align:start}
    .lane h3{font-size:.9rem;margin:0;overflow-wrap:anywhere}
    .lane-heading{display:flex;align-items:center;justify-content:space-between;gap:.4rem;margin-bottom:.75rem}
    .count{font-size:.75rem;font-weight:700;border:1px solid var(--line);padding:.15rem .4rem;border-radius:3rem}
    .cards{list-style:none;padding:0;margin:0;display:grid;gap:.55rem}
    .card{border:1px solid var(--line);border-radius:.65rem;padding:.7rem;background:var(--surface)}
    .card strong,.card span{display:block;overflow-wrap:anywhere}
    .card strong{font-size:.875rem}
    .card span{font-size:.78rem;color:var(--muted);margin-top:.2rem}
    .move{display:block;font-size:.72rem;margin-top:.7rem}
    .move select{display:block;width:100%;margin-top:.25rem}
    .notice{font-size:.8rem;margin:.6rem 0 0;color:var(--muted)}
    .live{margin:.25rem 0 .7rem}
    .live:empty{display:none}
    @media(max-width:600px){.lanes{grid-auto-columns:min(84vw,18rem)}}
  `],
  template: `
    <section aria-labelledby="lead-board-heading" [attr.aria-busy]="loading()">
      <div class="board-heading">
        <div><h2 id="lead-board-heading">Lead pipeline</h2><p>Review active conversations by stage. @if(editable()){Use each card’s menu to move it.}</p></div>
        <button mat-button type="button" (click)="load()" [disabled]="loading() || saving() !== null">Refresh</button>
      </div>
      <p #liveMessage class="live" role="status" tabindex="-1">{{status()}}</p>
      @if(error()){<p class="error" role="alert">{{error()}}</p>}
      @if(loading() && !lanes().length){<p class="muted">Loading lead stages…</p>}
      @if(lanes().length){
        <div class="lanes" tabindex="0" role="region" aria-label="Lead stages, horizontally scrollable">
          @for(lane of lanes();track lane.stage){
            <section class="lane" [attr.aria-labelledby]="'lead-stage-'+lane.stage">
              <div class="lane-heading">
                <h3 [id]="'lead-stage-'+lane.stage">{{label(lane.stage)}}</h3>
                <span class="count" [attr.aria-label]="lane.total+' leads'">{{lane.total}}</span>
              </div>
              <ul class="cards">
                @for(card of lane.records;track card.id){
                  <li class="card">
                    <strong>{{card.name}}</strong>
                    @if(card.company){<span>{{card.company}}</span>}
                    @if(card.assignee){<span>Assigned to {{card.assignee}}</span>}
                    @if(card.followUp){<span>Follow-up: {{card.followUp}}</span>}
                    @if(editable()){<label class="move">Move lead
                      <select [attr.aria-label]="'Move '+card.name+' to stage'" [value]="card.stage"
                        [disabled]="saving() !== null || loading()" (change)="move(card,$event)">
                        @for(stage of stages;track stage){
                          <option [value]="stage" [selected]="card.stage === stage">{{label(stage)}}</option>
                        }
                      </select>
                    </label>}
                  </li>
                }
              </ul>
              @if(!lane.total){<p class="notice">No leads in this stage.</p>}
              @if(lane.total>lane.records.length){
                <p class="notice">Showing {{lane.records.length}} of {{lane.total}}. Use the directory to see older leads.</p>
              }
            </section>
          }
        </div>
      }
    </section>
  `
})
export class LeadBoardComponent {
  readonly token = input.required<string>();
  readonly editable=input(true);
  readonly stages = leadStages;
  readonly lanes = signal<Lane[]>([]);
  readonly loading = signal(false);
  readonly saving = signal<number | null>(null);
  readonly status = signal('');
  readonly error = signal('');
  private readonly http = inject(HttpClient);
  private readonly destroyRef = inject(DestroyRef);
  private readonly live = viewChild<ElementRef<HTMLElement>>('liveMessage');
  private epoch = 0;

  constructor() {
    effect(() => {
      if (this.token()) untracked(() => this.load());
    });
  }

  label(stage: Stage): string {
    return stage.toLowerCase().split('_').map(word => word[0].toUpperCase() + word.slice(1)).join(' ');
  }

  private headers(): HttpHeaders {
    return new HttpHeaders({Authorization: 'Bearer ' + this.token()});
  }

  load(restoreFocus = false): void {
    const epoch = ++this.epoch;
    this.loading.set(true);
    this.error.set('');
    this.http.get<{lanes: Lane[]}>('/api/leads/board?pageSize=20', {headers: this.headers()})
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: result => {
          if (epoch !== this.epoch) return;
          this.lanes.set(result.lanes);
          this.loading.set(false);
          if (restoreFocus) this.live()?.nativeElement.focus({preventScroll:true});
        },
        error: () => {
          if (epoch !== this.epoch) return;
          this.error.set('The lead board could not load. Try refreshing.');
          this.loading.set(false);
        }
      });
  }

  move(card: Card, event: Event): void {
    const select = event.target as HTMLSelectElement;
    const stage = this.stages.find(value => value === select.value);
    select.value = card.stage;
    if (!stage || stage === card.stage || this.saving() !== null || this.loading()) return;
    const epoch = this.epoch;
    this.saving.set(card.id);
    this.status.set('');
    this.error.set('');
    this.http.patch<Card>('/api/leads/' + card.id + '/stage', {stage, version: card.version}, {headers: this.headers()})
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: result => {
          this.saving.set(null);
          if (epoch !== this.epoch) return;
          this.status.set(result.name + ' moved to ' + this.label(result.stage) + '.');
          this.load(true);
        },
        error: result => {
          this.saving.set(null);
          if (epoch !== this.epoch) return;
          this.error.set(result.status === 409 ? 'This lead changed elsewhere. Refresh the board before moving it.' :
            'This lead could not be moved. Try again.');
        }
      });
  }
}

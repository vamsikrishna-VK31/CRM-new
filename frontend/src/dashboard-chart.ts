import {Component,ElementRef,OnDestroy,effect,input,signal,viewChild} from '@angular/core';
import type {ApexOptions} from 'apexcharts';

@Component({selector:'crm-dashboard-chart',template:`
<div #chart class="chart-visual" aria-hidden="true"></div>
@if(error()){<p class="muted" role="status">Chart unavailable. The data table below is still available.</p>}
`})
export class DashboardChart implements OnDestroy{
 readonly labels=input<readonly string[]>([]);
 readonly series=input<readonly {name:string;data:readonly number[]}[]>([]);
 readonly type=input<'line'|'area'|'bar'>('area');
 readonly dark=input(false);
 readonly currency=input(true);
 readonly chart=viewChild<ElementRef<HTMLDivElement>>('chart');
 private active?:{destroy():void}; private ticket=0;
 readonly error=signal(false);
 constructor(){
  effect(()=>{
   const el=this.chart()?.nativeElement, labels=[...this.labels()], series=this.series().map(s=>({name:s.name,data:[...s.data]}));
   const dark=this.dark(), type=this.type(), currency=this.currency(), t=++this.ticket;
   this.active?.destroy(); this.active=undefined;this.error.set(false);
   if(!el||!labels.length||!series.length)return;
   void import('apexcharts').then(({default:ApexCharts})=>{
    if(t!==this.ticket)return;
    const fmt=new Intl.NumberFormat('en-IN',{notation:'compact',maximumFractionDigits:1});
    const tip=new Intl.NumberFormat('en-IN',{style:currency?'currency':'decimal',currency:'INR',maximumFractionDigits:0});
    const opts:ApexOptions={
     chart:{type,height:270,toolbar:{show:false},zoom:{enabled:false},fontFamily:'inherit',foreColor:dark?'#b2c1da':'#536381',animations:{enabled:false},parentHeightOffset:0},
     series,colors:dark?['#82adff','#4bdfbf','#f7b956']:['#315efb','#05816a','#a45804'],
     xaxis:{categories:labels,tickAmount:Math.min(labels.length,7),axisBorder:{show:false},axisTicks:{show:false},labels:{rotate:0,hideOverlappingLabels:true,trim:true}},
     yaxis:{labels:{formatter:v=>(currency?'₹':'')+fmt.format(v)}},
     grid:{borderColor:dark?'#2b3b57':'#e3eaf5',strokeDashArray:4},
     stroke:{curve:'smooth',width:type==='bar'?0:2.6},
     fill:type==='area'?{type:'gradient',gradient:{opacityFrom:.25,opacityTo:.02,stops:[0,96]}}:{opacity:1},
     legend:{show:false},dataLabels:{enabled:false},tooltip:{theme:dark?'dark':'light',shared:true,intersect:false,y:{formatter:v=>tip.format(v)}}
    };
    const chart=new ApexCharts(el,opts);this.active=chart;
    void chart.render().catch(()=>{if(t===this.ticket)this.error.set(true);});
   }).catch(()=>{if(t===this.ticket)this.error.set(true);});
  });
 }
 ngOnDestroy(){++this.ticket;this.active?.destroy();}
}

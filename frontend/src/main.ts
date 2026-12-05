import {Component, inject, signal} from '@angular/core';
import {bootstrapApplication} from '@angular/platform-browser';
import {FormsModule} from '@angular/forms';
import {HttpClient, provideHttpClient, withInterceptors} from '@angular/common/http';
import {MatButtonModule} from '@angular/material/button';
import {provideStore} from '@ngrx/store';
@Component({selector:'crm-root',imports:[FormsModule,MatButtonModule],template:`
@if(!token()){<main class="login"><form (ngSubmit)="login()"><h1>CRM-New</h1><p>Sign in to your workspace</p><label>Username<input name="user" [(ngModel)]="username" required></label><label>Password<input name="password" type="password" [(ngModel)]="password" required></label><button mat-flat-button type="submit">Sign in</button><p role="alert">{{error()}}</p></form></main>}
@else{<div class="shell" [class.dark]="dark()"><aside><h2>CRM-New</h2>@for(item of modules;track item){<button class="nav" [class.active]="selected()===item" (click)="selected.set(item)">{{item}}</button>}</aside><main><header><span>Business workspace</span><button mat-button (click)="dark.set(!dark())">Toggle theme</button><button mat-button (click)="logout()">Sign out</button></header><section><h1>{{selected()}}</h1><p class="notice">This module is not yet connected to business data.</p></section></main></div>}`})
class App {private http=inject(HttpClient); token=signal('');dark=signal(false);selected=signal('Dashboard');error=signal('');username='admin';password='';modules=['Dashboard','Leads','Customers','Products','Inventory','Sales','Purchases','Payments','Expenses','Profit Analytics','Business Intelligence','Employees','Reports','Notifications','Administration'];login(){this.error.set('');this.http.post<{token:string}>('/api/auth/login',{username:this.username,password:this.password}).subscribe({next:r=>{this.token.set(r.token);this.password=''},error:()=>this.error.set('Unable to sign in. Check credentials and server.')})}logout(){this.token.set('');this.selected.set('Dashboard')}}
bootstrapApplication(App,{providers:[provideHttpClient(),provideStore()]}).catch(console.error);

import test from 'node:test';
import assert from 'node:assert/strict';
import {contactDirectoryPath} from '../src/contact-directory-path.ts';
test('keeps the existing list API for unfiltered and reset views',()=>{
  assert.equal(contactDirectoryPath('leads',2),'/api/leads?page=2&size=25');
  assert.equal(contactDirectoryPath('customers',0,{query:'  ',stage:'WON'}),'/api/customers?page=0&size=25');
});
test('saved filters use the filtered endpoint and cannot inject unrelated query parameters',()=>{
  const result=contactDirectoryPath('leads',1,{query:'Acme & Co',tag:'x&page=9',stage:'WON',segment:'Ignored'});
  const url=new URL(result,'https://fixture.invalid');
  assert.equal(url.pathname,'/api/leads/filtered');
  assert.equal(url.searchParams.get('page'),'1');
  assert.equal(url.searchParams.get('tag'),'x&page=9');
  assert.equal(url.searchParams.get('query'),'Acme & Co');
  assert.equal(url.searchParams.get('stage'),'WON');
  assert.equal(url.searchParams.has('segment'),false);
});

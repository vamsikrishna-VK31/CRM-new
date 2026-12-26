const el = id => document.getElementById(id);
const money = cents => (cents/100).toLocaleString('en-IN',{style:'currency',currency:'INR'});
const node = (tag,text) => Object.assign(document.createElement(tag),{textContent:text});
let products=[], busy=false, attempt;
const selected = () => products.filter(p=>p.quantity);
const cost = p => Math.round(p.price*100)*p.quantity;

function basket(){
  const lines=selected();
  const total=money(lines.reduce((sum,p)=>sum+cost(p),0));
  el('summary').replaceChildren(...lines.map(p=>node('p',p.quantity+' × '+p.name+' · '+money(cost(p)))),
    node('b', lines.length?'Total '+total:'Your basket is empty'));
  el('jump').textContent='View basket · '+total;
  el('submit').disabled=busy || !lines.length;
}

function render(){
  const query=el('search').value.trim().toLowerCase();
  const rows=products.filter(p=>p.name.toLowerCase().includes(query)).map(p=>{
    const row=node('article',''), label=node('div',''), controls=node('span','');
    label.append(node('b',p.name),node('div',money(Math.round(p.price*100))));
    const count=node('output',p.quantity);
    const minus=node('button','−'), plus=node('button','+');
    function refresh(){
      count.value=p.quantity;
      minus.disabled=busy || p.quantity===0;
      plus.disabled=busy || p.quantity===99;
    }
    for(const [button,delta] of [[minus,-1],[plus,1]]){
      button.setAttribute('aria-label',(delta===1?'Add ':'Remove ')+p.name);
      button.onclick=()=>{
        if(delta===1 && !p.quantity && selected().length>=50){
          el('error').textContent='Choose up to 50 different items.';return;
        }
        p.quantity+=delta;refresh();basket();
      };
    }
    refresh();controls.append(minus,count,plus);row.append(label,controls);
    return row;
  });
  el('items').replaceChildren(...(rows.length?rows:[node('p',query?'No matching items.':'No items available yet.')]));
  basket();
}
el('search').oninput=render;
el('cart').onsubmit=async event=>{
  event.preventDefault();
  if(busy || !selected().length)return;
  const form=new FormData(el('cart'));
  const customerName=form.get('customerName').trim();
  if(!customerName){el('error').textContent='Enter your name.';return;}
  const data={customerName,phone:form.get('phone'),lines:selected().map(({id,quantity,price})=>({id,quantity,price}))};
  const key=JSON.stringify(data);
  busy=true;render();el('error').textContent='Sending order…';
  try{
    if(attempt?.key!==key)attempt={key,id:crypto.randomUUID()};
    const r=await fetch('/api/shop/orders',{method:'POST',headers:{'Content-Type':'application/json'},
      body:JSON.stringify({...data,id:attempt.id})});
    if(r.status===409){el('error').textContent='An item or price changed. Reload and check your basket.';return;}
    if(!r.ok)throw Error();
    el('reference').textContent=(await r.json()).id;
    el('shop').style.display='none';el('receipt').hidden=false;el('receipt').focus();
    el('cart').reset();
  }catch{el('error').textContent='Could not confirm your order. Retry without changing the details.';}
  finally{busy=false;render();}
};
try{
  const r=await fetch('/api/shop/items',{cache:'no-store'});
  if(!r.ok)throw Error();
  products=(await r.json()).map(p=>({...p,quantity:0}));
  render();
}catch{el('items').textContent='Unable to load items. Reload to try again.';}

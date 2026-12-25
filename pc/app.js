(() => {
  "use strict";
  const API = "https://chutki-api.nurhussainpramanik15.workers.dev";
  const root = document.getElementById("app");
  const toastRoot = document.getElementById("toast-root");
  function readSecurityPrefs() {
    const defaults={desktopNotifications:false,scamShieldEnabled:true,duplicateOrderGuardEnabled:true};
    try { return Object.assign({},defaults,JSON.parse(localStorage.getItem("chutki_store_pc_security")||"{}")); } catch (_) { return defaults; }
  }
  const state = { token:null, user:null, store:null, orders:[], products:[], page:"dashboard", selectedProduct:null, busy:false, poll:null, loading:false, earnings:null, feedbacks:[], securityContext:{customers:[],riders:[]}, pickupCodes:{}, seenOrderIds:new Set(), primedOrders:false, safeMarkedOrderIds:new Set(), reportedOrderIds:new Set(), securityPrefs:readSecurityPrefs(), ledgerFilter:"all" };
  const titles = { dashboard:"Overview", orders:"Orders", products:"Products", inventory:"Inventory", earnings:"Earnings report", security:"Security center", profile:"Store profile", support:"Support & feedback" };
  const $ = (selector, scope=document) => scope.querySelector(selector);
  const $$ = (selector, scope=document) => Array.from(scope.querySelectorAll(selector));
  const esc = value => String(value == null ? "" : value).replace(/[&<>"']/g, ch => ({ "&":"&amp;", "<":"&lt;", ">":"&gt;", '"':"&quot;", "'":"&#39;" }[ch]));
  const money = paise => new Intl.NumberFormat("en-IN",{style:"currency",currency:"INR",maximumFractionDigits:2}).format((Number(paise)||0)/100);
  const dateText = value => {
    if (!value) return "—";
    const d = new Date(value);
    return Number.isNaN(d.getTime()) ? String(value) : d.toLocaleString("en-IN",{dateStyle:"medium",timeStyle:"short"});
  };
  const statusClass = status => {
    const s=String(status||"").toLowerCase();
    if (["confirmed","preparing","ready_for_pickup","delivered","active"].includes(s)) return "green";
    if (["placed","pending","pending_approval"].includes(s)) return "yellow";
    if (["cancelled","rejected","suspended","blocked"].includes(s)) return "red";
    if (["out_for_delivery","picked_up"].includes(s)) return "blue";
    return "grey";
  };
  function toast(message, error=false) {
    const node=document.createElement("div");
    node.className="toast"+(error?" error":"");
    node.textContent=message;
    toastRoot.appendChild(node);
    setTimeout(()=>node.remove(),4500);
  }
  function persistToken(token) {
    state.token=token;
    if (window.chutkiDesktop && window.chutkiDesktop.saveToken) return window.chutkiDesktop.saveToken(token);
    try { localStorage.setItem("chutki_store_pc_token",token); } catch {}
    return Promise.resolve();
  }
  async function clearToken() {
    state.token=null; state.user=null; state.store=null;
    if (window.chutkiDesktop && window.chutkiDesktop.clearToken) {
      try { await window.chutkiDesktop.clearToken(); } catch {}
    }
    try { localStorage.removeItem("chutki_store_pc_token"); } catch {}
  }
  async function fetchJson(path, options, token) {
    const opts=options||{};
    const headers=new Headers(opts.headers||{});
    headers.set("Accept","application/json");
    if (opts.body !== undefined && !(opts.body instanceof FormData)) headers.set("Content-Type","application/json");
    if (token) headers.set("Authorization","Bearer "+token);
    const response=await fetch(API+path,{
      method:opts.method||"GET",headers,
      body:opts.body === undefined ? undefined : (typeof opts.body==="string" ? opts.body : JSON.stringify(opts.body)),
      cache:"no-store",credentials:"omit"
    });
    let data={};
    const raw=await response.text();
    if (raw) { try { data=JSON.parse(raw); } catch { throw new Error("Server returned an invalid response ("+response.status+")."); } }
    if (!response.ok || data.success===false) {
      const error=new Error(data.message||("Request failed ("+response.status+")."));
      error.status=response.status; error.code=data.code||"";
      throw error;
    }
    return data;
  }
  async function api(path, options, allowRefresh=true) {
    const token=state.token;
    try {
      return await fetchJson(path,options,token);
    } catch (error) {
      if (error.status===401 && token && allowRefresh && path!=="/api/auth/refresh") {
        try {
          const rotated=await fetchJson("/api/auth/refresh",{method:"POST",body:{}},token);
          if (!rotated.token) throw new Error("Session refresh did not return a token.");
          await persistToken(rotated.token);
          return await fetchJson(path,options,rotated.token);
        } catch (refreshError) {
          await clearToken();
          renderLogin("Session expired. Please sign in again.");
          throw refreshError;
        }
      }
      throw error;
    }
  }
  function storeApproved(store) {
    const status=String(store.status||"pending").toLowerCase();
    const approved=store.approved===1 || store.approved===true || store.approved==="1";
    const suspended=store.suspended===1 || store.suspended===true || store.suspended==="1";
    return approved && status==="active" && !suspended;
  }
  function getStoreNote(store) {
    if (store.suspended===1 || store.suspended===true || store.suspended==="1") return "This Store is suspended by Admin. Contact Admin for review.";
    return store.admin_note || "Your Store profile is waiting for Admin approval. Operational features remain locked until it is approved.";
  }
  async function verifySession() {
    const data=await api("/api/auth/me");
    const user=data.user||{};
    if (String(user.role||"").toLowerCase()!=="store") {
      await clearToken();
      throw new Error("This account is not a Store Partner account.");
    }
    if (!data.store) throw new Error("Store profile is missing from the verified account response.");
    state.user=user; state.store=data.store;
    return data;
  }
  async function signOut() {
    const oldToken=state.token;
    if (oldToken) {
      try { await fetchJson("/api/auth/logout",{method:"POST",body:{}},oldToken); } catch {}
    }
    await clearToken();
    state.orders=[];state.products=[];
    stopPolling();
    renderLogin("You have been signed out.");
  }
  function renderLogin(message) {
    root.innerHTML='<main class="login-page"><section class="login-card"><div class="login-mark">C</div><h1>Chutki Store</h1><p>Secure Store Partner desktop panel. Sign in with your existing Store account.</p>'+(message?'<div class="notice">'+esc(message)+'</div>':'')+'<form id="login-form"><div class="field"><label for="login-email">Email address</label><input id="login-email" name="email" type="email" autocomplete="username" required placeholder="store@example.com"></div><div class="field"><label for="login-password">Password</label><input id="login-password" name="password" type="password" autocomplete="current-password" required placeholder="Enter password"></div><button class="btn primary" id="login-submit" type="submit">Sign in securely</button><p class="small-text muted" id="login-help">Only approved Store Partner accounts can access orders and products.</p></form></section></main>';
    const form=$("#login-form");
    form.addEventListener("submit",async event=>{
      event.preventDefault();
      const submit=$("#login-submit");submit.disabled=true;submit.textContent="Verifying…";
      try {
        const email=$("#login-email").value.trim();
        const password=$("#login-password").value;
        const result=await fetchJson("/api/auth/login",{method:"POST",body:{email,password}},null);
        if (!result.token || !result.user || String(result.user.role||"").toLowerCase()!=="store") throw new Error("This account does not have Store Partner permission.");
        await persistToken(result.token);
        await verifySession();
        if (!storeApproved(state.store)) {
          renderApproval();
          return;
        }
        await openPanel();
      } catch(error) {
        submit.disabled=false;submit.textContent="Sign in securely";
        toast(error.message||"Sign in failed.",true);
        $("#login-help").textContent=error.message||"Sign in failed. Please try again.";
      }
    });
  }
  function renderApproval() {
    const store=state.store||{};
    const suspended=store.suspended===1||store.suspended===true||store.suspended==="1";
    root.innerHTML='<main class="access-screen"><section class="access-card"><div class="login-mark" style="margin:0 auto 18px">C</div><h1>'+(suspended?"Store account suspended":"Admin approval pending")+'</h1><p class="muted" style="line-height:1.7">'+esc(getStoreNote(store))+'</p><p class="muted small-text">Account: '+esc(state.user&&state.user.email)+'</p><button id="approval-logout" class="btn primary">Sign out</button></section></main>';
    $("#approval-logout").addEventListener("click",signOut);
  }
  function navButton(page,glyph,label) {
    return '<button class="nav '+(state.page===page?"active":"")+'" data-nav="'+page+'"><span class="glyph">'+glyph+'</span>'+label+'</button>';
  }
  function renderShell() {
    const storeName=(state.store&&state.store.name)||"Store Partner";
    const isOpen=state.store && (state.store.is_open===1||state.store.is_open===true||state.store.is_open==="1");
    root.innerHTML='<div class="layout"><aside class="sidebar"><div class="brand"><div class="brand-mark">C</div><div><h1>Chutki Store</h1><p>Partner desktop</p></div></div><div class="nav-label">Workspace</div>'+navButton("dashboard","▦","Overview")+navButton("orders","▤","Orders")+navButton("products","▧","Products")+navButton("inventory","▥","Inventory")+navButton("earnings","₹","Earnings report")+navButton("security","盾","Security center")+navButton("profile","◉","Store Profile")+navButton("support","✉","Support & feedback")+'<div class="side-bottom">Connected to Chutki production services.<br>Store data is synced from the shared backend.</div></aside><section class="main"><header class="topbar"><div><div class="eyebrow">Store workspace</div><h2>'+esc(titles[state.page])+'</h2></div><div class="top-actions"><div class="store-pill"><span class="dot" style="background:'+(isOpen?"#22c55e":"#fbbf24")+'"></span>'+esc(storeName)+'</div><button class="btn subtle" id="refresh-all">Refresh</button><button class="btn subtle" id="logout">Sign out</button></div></header><main class="content" id="page-content">'+renderPage()+'</main></section></div>';
    $$("[data-nav]").forEach(button=>button.addEventListener("click",()=>{
      state.page=button.dataset.nav;state.selectedProduct=null;renderShell();
    }));
    $("#logout").addEventListener("click",signOut);
    $("#refresh-all").addEventListener("click",()=>refreshData(true));
    bindPage();
  }
  function renderPage() {
    if (state.page==="orders") return renderOrdersPage();
    if (state.page==="products") return renderProductsPage();
    if (state.page==="inventory") return renderInventoryPage();
    if (state.page==="earnings") return renderEarningsPage();
    if (state.page==="security") return renderSecurityPage();
    if (state.page==="profile") return renderProfilePage();
    if (state.page==="support") return renderSupportPage();
    return renderDashboardPage();
  }
  function renderDashboardPage() {
    const active=state.orders.filter(o=>["placed","confirmed","preparing","ready_for_pickup","out_for_delivery"].includes(String(o.status||"").toLowerCase()));
    const waiting=state.orders.filter(o=>String(o.status||"").toLowerCase()==="placed");
    const products=state.products.length;
    const low=state.products.filter(p=>p.stock!==undefined&&p.stock!==null&&Number(p.stock)<=5).length;
    const recent=state.orders.slice(0,5);
    const isOpen=state.store&&(state.store.is_open===1||state.store.is_open===true||state.store.is_open==="1");
    return '<div class="page-head"><div><h3>Good day, '+esc((state.store&&state.store.name)||"Store Partner")+'</h3><p>Your orders, catalog and store availability at a glance.</p></div><button class="btn '+(isOpen?"danger":"primary")+'" id="duty-toggle">'+(isOpen?"Close Store":"Open Store")+'</button></div><section class="grid stats"><article class="card"><div class="stat-label">Active orders</div><div class="stat-value">'+active.length+'</div><div class="stat-foot">Orders currently in progress</div></article><article class="card"><div class="stat-label">New orders waiting</div><div class="stat-value">'+waiting.length+'</div><div class="stat-foot">Needs your attention</div></article><article class="card"><div class="stat-label">Catalog products</div><div class="stat-value">'+products+'</div><div class="stat-foot">Products linked to this Store</div></article><article class="card"><div class="stat-label">Low stock items</div><div class="stat-value">'+low+'</div><div class="stat-foot">Stock quantity at or below 5</div></article></section><section class="split"><article class="card"><div class="row between"><h4 class="section-title">Recent orders</h4><button class="btn small" data-go="orders">View all orders</button></div>'+(recent.length?'<div class="table-wrap"><table><thead><tr><th>Order</th><th>Status</th><th>Placed</th></tr></thead><tbody>'+recent.map(o=>'<tr><td><strong>'+esc(o.id)+'</strong></td><td><span class="badge '+statusClass(o.status)+'">'+esc(o.status)+'</span></td><td>'+esc(dateText(o.created_at))+'</td></tr>').join("")+'</tbody></table></div>':'<div class="empty">No orders found yet.</div>')+'</article><article class="card"><h4 class="section-title">Store status</h4><div class="row between"><span class="muted">Customer app visibility</span><span class="badge '+(isOpen?"green":"yellow")+'">'+(isOpen?"Open":"Closed")+'</span></div><p class="muted small-text" style="line-height:1.7;margin-top:14px">Use the Open/Close control to update the live Store availability. Your Admin approval and operating-hour rules still apply.</p><div class="notice" style="margin-top:18px">Order and product information is loaded from your Store account on the Chutki production backend.</div><button class="btn primary" data-go="products">Manage products</button></article></section>';
  }
  function renderOrdersPage() {
    const orders=state.orders;
    return '<div class="page-head"><div><h3>Orders</h3><p>Review new orders and update preparation status.</p></div><span class="badge blue">'+orders.length+' loaded</span></div><div class="notice">Pickup codes are sensitive. Share a code only with the assigned Rider when they arrive at your Store.</div>'+(orders.length?'<div class="order-list">'+orders.map(orderCard).join("")+'</div>':'<div class="empty">No Store orders found.</div>');
  }
  function orderCard(order) {
    const status=String(order.status||"").toLowerCase();
    const items=Array.isArray(order.items)?order.items:[];
    const itemText=items.map(item=>esc(item.product_name||"Product")+" × "+Number(item.quantity||1)).join(" · ");
    let buttons="";
    if(status==="placed") buttons+='<button class="btn primary small" data-order-action="accept" data-id="'+esc(order.id)+'">Accept order</button><button class="btn danger small" data-order-action="reject" data-id="'+esc(order.id)+'">Reject</button>';
    if(status==="confirmed") buttons+='<button class="btn primary small" data-order-action="prepare" data-id="'+esc(order.id)+'">Start preparing</button><button class="btn danger small" data-order-action="reject" data-id="'+esc(order.id)+'">Reject</button>';
    if(status==="preparing") buttons+='<button class="btn primary small" data-order-action="ready" data-id="'+esc(order.id)+'">Mark ready for pickup</button>';
    if(status==="ready_for_pickup") buttons+='<span class="muted small-text">Waiting for Rider pickup verification</span>';
    return '<article class="order-card"><div class="order-top"><div><div class="order-id">Order #'+esc(order.id)+'</div><div class="order-meta">Placed: '+esc(dateText(order.created_at))+'<br>Customer: '+esc(order.customer_name||"Customer")+' · '+esc(order.customer_phone||"No phone")+'<br>Delivery address: '+esc(order.customer_address||"Not provided")+'</div></div><div style="text-align:right"><span class="badge '+statusClass(status)+'">'+esc(status)+'</span><div style="font-size:17px;font-weight:850;margin-top:10px">'+money(order.total_paise)+'</div></div></div><div class="order-items">'+(itemText||"Items not available")+'</div><div class="order-actions">'+buttons+'</div></article>';
  }
  function resolveImageUrl(raw) {
    const value=String(raw||"").trim();
    if(/^https:\/\//i.test(value)) return value;
    if(value.startsWith("/api/")) return API+value;
    if(value.startsWith("api/")) return API+"/"+value;
    if(/^products\/[A-Za-z0-9_-]+\/[A-Fa-f0-9-]+\.(jpg|png|webp)$/i.test(value)) {
      return API+"/api/product-images/"+value.split("/").map(encodeURIComponent).join("/");
    }
    return "";
  }
  function renderProductsPage() {
    const selected=state.selectedProduct;
    const p=selected||{};
    const image=resolveImageUrl(p.image_key);
    return '<div class="page-head"><div><h3>Products & Inventory</h3><p>Add products, update stock and control product availability.</p></div><button class="btn primary" id="new-product">Add product</button></div><section class="split"><article class="card"><h4 class="section-title">Your catalog ('+state.products.length+')</h4>'+(state.products.length?'<div class="product-list">'+state.products.map(productRow).join("")+'</div>':'<div class="empty">No products in this Store catalog yet.</div>')+'</article><article class="card"><div class="row between"><h4 class="section-title">'+(selected?"Edit product":"Add a product")+'</h4>'+(selected?'<button class="btn small" id="cancel-edit">New</button>':'')+'</div><form id="product-form"><div class="form-grid"><div class="field full"><label>Product name</label><input name="name" required maxlength="100" value="'+esc(p.name||"")+'" placeholder="Product name"></div><div class="field"><label>Category</label><input name="category" required maxlength="60" value="'+esc(p.category||"")+'" placeholder="Grocery, Fruits…"></div><div class="field"><label>Selling price (₹)</label><input name="price" type="number" min="0.01" step="0.01" required value="'+(p.price_paise!=null?Number(p.price_paise)/100:"")+'"></div><div class="field"><label>MRP (₹)</label><input name="mrp" type="number" min="0.01" step="0.01" value="'+(p.mrp_paise!=null?Number(p.mrp_paise)/100:"")+'"></div><div class="field"><label>Stock quantity</label><input name="stock" type="number" min="0" max="1000000" step="1" required value="'+(p.stock!=null?Number(p.stock):0)+'"></div><div class="field full"><label>Description</label><textarea name="description" maxlength="240">'+esc(p.description||"")+'</textarea></div><div class="field full"><label>Search keywords</label><input name="keywords" maxlength="300" value="'+esc(p.search_keywords||"")+'"></div><div class="field full"><label>Product image URL (HTTPS)</label><input name="image" type="url" value="'+esc(image)+'" placeholder="https://…"></div><div class="field full"><label>Or upload a product image (JPEG, PNG or WebP; maximum 512 KB)</label><input name="image_file" type="file" accept="image/jpeg,image/png,image/webp"></div><div class="field full"><label class="row"><input name="available" type="checkbox" style="width:auto" '+(selected?(p.available===1||p.available===true||p.available==="1"?"checked":""):"checked")+'> Product available to customers</label></div></div><div class="form-actions"><button type="submit" class="btn primary" id="save-product">'+(selected?"Save changes":"Create product")+'</button></div></form></article></section>';
  }
  function productRow(p) {
    const safeImage=resolveImageUrl(p.image_key);
    const available=p.available===1||p.available===true||p.available==="1";
    return '<div class="product-row"><img class="product-image" src="'+esc(safeImage)+'" alt=""><div><div class="product-name">'+esc(p.name)+'</div><div class="product-meta">'+esc(p.category||"Uncategorised")+' · '+money(p.price_paise)+' · Stock '+(p.stock==null?"—":Number(p.stock))+'</div><div style="margin-top:7px"><span class="badge '+(available?"green":"grey")+'">'+(available?"Available":"Hidden")+'</span> <span class="badge '+(String(p.approval_status||"").toLowerCase()==="approved"?"green":"yellow")+'">'+esc(p.approval_status||"pending")+'</span></div></div><div class="product-controls"><button class="btn small" data-edit="'+esc(p.id)+'">Edit</button><button class="btn small" data-stock-toggle="'+esc(p.id)+'">'+(available?"Hide":"Show")+'</button><button class="btn danger small" data-delete="'+esc(p.id)+'">Delete</button></div></div>';
  }
  function renderProfilePage() {
    const s=state.store||{};
    const entries=[
      ["Store name",s.name],["Email",state.user&&state.user.email],["Phone",s.phone],["Address",s.address],
      ["Category / Cuisine",s.cuisine],["Operating hours",s.hours],["Approval status",s.status],["Customer app status",(s.is_open===1||s.is_open===true||s.is_open==="1")?"Open":"Closed"]
    ];
    return '<div class="page-head"><div><h3>Store profile</h3><p>Read-only account information from the verified Store profile.</p></div></div><div class="notice warning">Payment and payout settings are intentionally not included in this desktop panel.</div><article class="card"><div class="profile-grid">'+entries.map(e=>'<div class="profile-item"><div class="label">'+esc(e[0])+'</div><div class="value">'+esc(e[1]||"—")+'</div></div>').join("")+'</div></article>';
  }
  function bindPage() {
    $(".product-image").forEach(img=>img.addEventListener("error",()=>{img.style.visibility="hidden";}));
    $("[data-go]").forEach(b=>b.addEventListener("click",()=>{state.page=b.dataset.go;renderShell();}));
    const duty=$("#duty-toggle");
    if(duty)duty.addEventListener("click",toggleDuty);
    $$("[data-order-action]").forEach(b=>b.addEventListener("click",()=>orderAction(b.dataset.id,b.dataset.orderAction,b)));
    const newProduct=$("#new-product"), cancelEdit=$("#cancel-edit");
    if(newProduct)newProduct.addEventListener("click",()=>{state.selectedProduct=null;renderShell();});
    if(cancelEdit)cancelEdit.addEventListener("click",()=>{state.selectedProduct=null;renderShell();});
    const form=$("#product-form");
    if(form)form.addEventListener("submit",saveProduct);
    $$("[data-edit]").forEach(b=>b.addEventListener("click",()=>{state.selectedProduct=state.products.find(p=>String(p.id)===b.dataset.edit)||null;renderShell();}));
    $$("[data-stock-toggle]").forEach(b=>b.addEventListener("click",()=>toggleAvailability(b.dataset.stockToggle,b)));
    $$("[data-delete]").forEach(b=>b.addEventListener("click",()=>deleteProduct(b.dataset.delete,b)));
  }
  async function loadOrders() {
    const data=await api("/api/store/orders");
    state.orders=Array.isArray(data.orders)?data.orders:[];
    state.orders.sort((a,b)=>new Date(b.created_at||0)-new Date(a.created_at||0));
  }
  async function loadProducts() {
    const data=await api("/api/store/products");
    state.products=Array.isArray(data.products)?data.products:[];
  }
  async function loadStoreProfile() {
    const data=await api("/api/store/profile");
    if(data.store) state.store=Object.assign({},state.store||{},data.store);
  }
  async function refreshData(showToast=false) {
    if(state.loading)return;
    state.loading=true;
    try {
      const results=await Promise.allSettled([loadOrders(),loadProducts(),loadStoreProfile()]);
      const failures=results.filter(r=>r.status==="rejected");
      if(failures.length) {
        const first=failures[0].reason;
        if(showToast)toast(first.message||"Some Store data could not be refreshed.",true);
      } else if(showToast) toast("Store data refreshed.");
      renderShell();
    } finally { state.loading=false; }
  }
  async function openPanel() {
    if(!storeApproved(state.store)){renderApproval();return;}
    state.page="dashboard";
    await refreshData(false);
    startPolling();
  }
  function startPolling() {
    stopPolling();
    state.poll=setInterval(async()=>{
      if(document.hidden||state.loading||!state.token)return;
      try { await Promise.all([loadOrders(),loadProducts(),loadStoreProfile()]);renderShell(); }
      catch(error){ if(error.status===401)toast("Session expired. Sign in again.",true); }
    },20000);
  }
  function stopPolling() { if(state.poll){clearInterval(state.poll);state.poll=null;} }
  async function toggleDuty() {
    const button=$("#duty-toggle");
    const isOpen=state.store&&(state.store.is_open===1||state.store.is_open===true||state.store.is_open==="1");
    button.disabled=true;
    try {
      const result=await api("/api/store/open-status",{method:"POST",body:{is_open:!isOpen}});
      state.store.is_open=result.is_open===true||result.is_open===1;
      toast(state.store.is_open?"Store is now open.":"Store is now closed.");
      renderShell();
    } catch(error){toast(error.message||"Could not update Store status.",true);button.disabled=false;}
  }
  async function orderAction(id,action,button) {
    const order=state.orders.find(o=>String(o.id)===String(id));
    if(!order)return;
    let rejectReason="";
    if(action==="reject") {
      const reason=window.prompt("Reason for rejecting this order:","Item unavailable");
      if(reason===null)return;
      rejectReason=reason.trim();
      if(!rejectReason){toast("Please enter a rejection reason.",true);return;}
    }
    button.disabled=true;
    try {
      let result;
      if(action==="accept") result=await api("/api/store/orders/status",{method:"POST",body:{order_id:id,status:"confirmed"}});
      if(action==="prepare") result=await api("/api/store/orders/status",{method:"POST",body:{order_id:id,status:"preparing"}});
      if(action==="ready") result=await api("/api/store/orders/ready-for-pickup",{method:"POST",body:{order_id:id}});
      if(action==="reject") result=await api("/api/store/orders/reject",{method:"POST",body:{order_id:id,reason:rejectReason}});
      if(result&&result.pickup_code) {
        toast("Pickup code: "+result.pickup_code+". Share only with the assigned Rider at your Store.");
      } else toast(action==="accept"?"Order accepted.":action==="prepare"?"Preparation started.":action==="ready"?"Order marked ready for pickup.":"Order rejected.");
      await loadOrders();renderShell();
    } catch(error){toast(error.message||"Order update failed.",true);button.disabled=false;}
  }
  async function saveProduct(event) {
    event.preventDefault();
    const form=event.currentTarget;
    const data=new FormData(form);
    const name=String(data.get("name")||"").trim();
    const category=String(data.get("category")||"").trim();
    const price=Number(data.get("price"));
    const mrp=Number(data.get("mrp")||data.get("price"));
    const stock=Number(data.get("stock"));
    const image=String(data.get("image")||"").trim();
    const fileInput=$('input[name="image_file"]',form);
    const file=fileInput.files&&fileInput.files[0];
    if(!name||!category||!Number.isFinite(price)||price<=0||!Number.isInteger(stock)||stock<0||stock>1000000) {
      toast("Enter a name, category, valid price and stock quantity.",true);return;
    }
    if(data.get("mrp") && (!Number.isFinite(mrp)||mrp<=0)){toast("Enter a valid MRP.",true);return;}
    if(mrp<price){toast("MRP must be equal to or higher than the selling price.",true);return;}
    const button=$("#save-product");button.disabled=true;button.textContent="Saving…";
    try {
      let imageKey=image;
      if(file) {
        if(file.size>524288){throw new Error("Product image must be 512 KB or smaller.");}
        if(!["image/jpeg","image/png","image/webp"].includes(file.type))throw new Error("Choose a JPEG, PNG or WebP image.");
        const dataUrl=await new Promise((resolve,reject)=>{const reader=new FileReader();reader.onload=()=>resolve(String(reader.result));reader.onerror=()=>reject(new Error("Image file could not be read."));reader.readAsDataURL(file);});
        const uploaded=await api("/api/store/images",{method:"POST",body:{data_url:dataUrl}});
        imageKey=uploaded.image_url||"";
      }
      if(!imageKey.startsWith("https://"))throw new Error("Add a secure HTTPS image URL or upload an image.");
      const payload={
        name:name,description:String(data.get("description")||"").trim(),
        price:price,mrp:(Number.isFinite(mrp)&&mrp>0)?mrp:price,
        discount_percent:(mrp>price)?Math.round((mrp-price)*100/mrp):0,
        category:category.toUpperCase(),search_keywords:String(data.get("keywords")||"").trim(),
        stock:stock,available:data.get("available")==="on",image_key:imageKey
      };
      if(state.selectedProduct) {
        await api("/api/store/products/"+encodeURIComponent(state.selectedProduct.id),{method:"PUT",body:payload});
        toast("Product updated.");
      } else {
        payload.request_id=(window.crypto&&crypto.randomUUID)?crypto.randomUUID().replace(/-/g,""):("storepc"+Date.now()+Math.random().toString(36).slice(2,12));
        const created=await api("/api/store/products",{method:"POST",body:payload});
        if(!payload.available && created.productId) {
          await api("/api/store/products/inventory",{method:"POST",body:{product_id:created.productId,available:false}});
        }
        toast("Product submitted for Admin verification.");
      }
      state.selectedProduct=null;await loadProducts();renderShell();
    } catch(error){toast(error.message||"Product save failed.",true);button.disabled=false;button.textContent=state.selectedProduct?"Save changes":"Create product";}
  }
  async function toggleAvailability(id,button) {
    const product=state.products.find(p=>String(p.id)===String(id));
    if(!product)return;
    const available=!(product.available===1||product.available===true||product.available==="1");
    button.disabled=true;
    try {
      await api("/api/store/products/inventory",{method:"POST",body:{product_id:id,available:available}});
      product.available=available?1:0;renderShell();toast(available?"Product is now visible.":"Product hidden from customers.");
    } catch(error){toast(error.message||"Availability update failed.",true);button.disabled=false;}
  }
  async function deleteProduct(id,button) {
    if(!window.confirm("Delete this product from your Store catalog?"))return;
    button.disabled=true;
    try {
      await api("/api/store/products/"+encodeURIComponent(id),{method:"DELETE"});
      state.products=state.products.filter(p=>String(p.id)!==String(id));
      if(state.selectedProduct&&String(state.selectedProduct.id)===String(id))state.selectedProduct=null;
      renderShell();toast("Product deleted.");
    } catch(error){toast(error.message||"Product delete failed.",true);button.disabled=false;}
  }
  async function init() {
    try {
      if(window.chutkiDesktop&&window.chutkiDesktop.getToken) state.token=await window.chutkiDesktop.getToken();
      else { try { state.token=localStorage.getItem("chutki_store_pc_token"); } catch {} }
      if(!state.token){renderLogin("");return;}
      try {
        await verifySession();
        if(!storeApproved(state.store)){renderApproval();return;}
        await openPanel();
      } catch(error) {
        if(error.status===401||error.status===403){await clearToken();renderLogin("Your Store session has expired. Please sign in again.");}
        else renderLogin(error.message||"Could not connect to the Store service. Try again.");
      }
    } catch(error) { renderLogin(error.message||"Could not restore the saved session."); }
  }
  window.addEventListener("beforeunload",stopPolling);
  init();
})();
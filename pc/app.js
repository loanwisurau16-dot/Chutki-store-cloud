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
    root.innerHTML='<main class="login-page"><section class="login-card"><img class="login-logo" src="./assets/chutki-store-wordmark.png" alt="Chutki Store logo"><h1>Chutki Store Partner Login</h1><p>Secure Store Partner desktop panel. Sign in with your existing Store account.</p>'+(message?'<div class="notice">'+esc(message)+'</div>':'')+'<form id="login-form"><div class="field"><label for="login-email">Email address</label><input id="login-email" name="email" type="email" autocomplete="username" required placeholder="store@example.com"></div><div class="field"><label for="login-password">Password</label><input id="login-password" name="password" type="password" autocomplete="current-password" required placeholder="Enter password"></div><button class="btn primary" id="login-submit" type="submit">Sign in securely</button><div class="row between" style="margin-top:14px"><button type="button" class="link-button" id="forgot-password">Forgot password?</button></div><p class="small-text muted" id="login-help">Only approved Store Partner accounts can access orders and products.</p></form></section></main>';
    const form=$("#login-form");
    form.addEventListener("submit",async event=>{
      event.preventDefault();
      const submit=$("#login-submit");submit.disabled=true;submit.textContent="Verifying…";
      const email=$("#login-email").value.trim();
      try {
        const password=$("#login-password").value;
        const result=await fetchJson("/api/auth/login",{method:"POST",body:{email,password}},null);
        if (!result.token || !result.user || String(result.user.role||"").toLowerCase()!=="store") throw new Error("This account does not have Store Partner permission.");
        await persistToken(result.token);
        await verifySession();
        if (!storeApproved(state.store)) { renderApproval(); return; }
        await openPanel();
      } catch(error) {
        if(error.code==="EMAIL_VERIFICATION_REQUIRED"){
          renderVerification(email,error.message||"Verify your Store email to continue.");
          return;
        }
        submit.disabled=false;submit.textContent="Sign in securely";
        toast(error.message||"Sign in failed.",true);
        $("#login-help").textContent=error.message||"Sign in failed. Please try again.";
      }
    });
    $("#forgot-password").addEventListener("click",()=>renderForgotPassword($("#login-email").value.trim()));
  }
  function renderVerification(email,message) {
    root.innerHTML='<main class="login-page"><section class="login-card"><img class="login-logo" src="./assets/chutki-store-wordmark.png" alt="Chutki Store logo"><h1>Verify Store email</h1><p>Enter the 6-digit verification code sent to '+esc(email)+'.</p><div class="notice">'+esc(message||"Email verification is required before login.")+'</div><form id="verify-form"><div class="field"><label>6-digit verification code</label><input name="code" inputmode="numeric" pattern="[0-9]{6}" maxlength="6" required placeholder="000000"></div><button class="btn primary" type="submit" id="verify-submit">Verify email</button></form><div class="row between" style="margin-top:14px"><button class="link-button" id="resend-verification" type="button">Resend code</button><button class="link-button" id="back-login" type="button">Back to sign in</button></div></section></main>';
    $("#verify-form").addEventListener("submit",async event=>{
      event.preventDefault();
      const button=$("#verify-submit"),code=new FormData(event.currentTarget).get("code");
      button.disabled=true;button.textContent="Checking…";
      try{
        const result=await fetchJson("/api/auth/store/verify-email",{method:"POST",body:{email:email,code:String(code).trim()}},null);
        if(!result.token)throw new Error("Verification did not return a secure session.");
        await persistToken(result.token);await verifySession();
        if(!storeApproved(state.store)){renderApproval();return;}
        await openPanel();
      }catch(error){toast(error.message||"Email verification failed.",true);button.disabled=false;button.textContent="Verify email";}
    });
    $("#resend-verification").addEventListener("click",async event=>{
      const button=event.currentTarget;button.disabled=true;
      try{await fetchJson("/api/auth/store/resend-verification",{method:"POST",body:{email:email}},null);toast("Verification code sent.");}
      catch(error){toast(error.message||"Could not resend verification code.",true);}
      finally{button.disabled=false;}
    });
    $("#back-login").addEventListener("click",()=>renderLogin("Sign in after email verification."));
  }
  function renderForgotPassword(email) {
    root.innerHTML='<main class="login-page"><section class="login-card"><img class="login-logo" src="./assets/chutki-store-wordmark.png" alt="Chutki Store logo"><h1>Reset Store password</h1><p>Enter your Store account email. If it is registered, a reset link will be sent.</p><form id="reset-form"><div class="field"><label>Email address</label><input name="email" type="email" required value="'+esc(email||"")+'" placeholder="store@example.com"></div><button class="btn primary" id="reset-submit" type="submit">Send reset link</button></form><button type="button" class="link-button" id="reset-back" style="margin-top:16px">Back to sign in</button></section></main>';
    $("#reset-form").addEventListener("submit",async event=>{
      event.preventDefault();
      const button=$("#reset-submit"),address=String(new FormData(event.currentTarget).get("email")||"").trim();
      button.disabled=true;button.textContent="Sending…";
      try{await fetchJson("/api/auth/forgot-password",{method:"POST",body:{email:address}},null);toast("Password reset request submitted. Check your email.");renderLogin("If the Store email is registered, a reset message has been sent.");}
      catch(error){toast(error.message||"Password reset request failed.",true);button.disabled=false;button.textContent="Send reset link";}
    });
    $("#reset-back").addEventListener("click",()=>renderLogin(""));
  }
  function renderApproval() {
    const store=state.store||{};
    const suspended=store.suspended===1||store.suspended===true||store.suspended==="1";
    root.innerHTML='<main class="access-screen"><section class="access-card"><img class="login-logo approval-logo" src="./assets/chutki-store-wordmark.png" alt="Chutki Store logo"><h1>'+(suspended?"Store account suspended":"Admin approval pending")+'</h1><p class="muted" style="line-height:1.7">'+esc(getStoreNote(store))+'</p><p class="muted small-text">Account: '+esc(state.user&&state.user.email)+'</p><button id="approval-logout" class="btn primary">Sign out</button></section></main>';
    $("#approval-logout").addEventListener("click",signOut);
  }
  function navButton(page,glyph,label) {
    return '<button class="nav '+(state.page===page?"active":"")+'" data-nav="'+page+'"><span class="glyph">'+glyph+'</span>'+label+'</button>';
  }
  function renderShell() {
    const storeName=(state.store&&state.store.name)||"Store Partner";
    const isOpen=state.store && (state.store.is_open===1||state.store.is_open===true||state.store.is_open==="1");
    root.innerHTML='<div class="layout"><aside class="sidebar"><div class="brand"><img class="brand-logo" src="./assets/chutki-store-wordmark.png" alt="Chutki Store"><div class="brand-caption">STORE PARTNER</div></div><div class="nav-label">Workspace</div>'+navButton("dashboard","▦","Overview")+navButton("orders","▤","Orders")+navButton("products","▧","Products")+navButton("inventory","▥","Inventory")+navButton("earnings","₹","Earnings report")+navButton("security","盾","Security center")+navButton("profile","◉","Store Profile")+navButton("support","✉","Support & feedback")+'<div class="side-bottom">Connected to Chutki production services.<br>Store data is synced from the shared backend.</div></aside><section class="main"><header class="topbar"><div><div class="eyebrow">Store workspace</div><h2>'+esc(titles[state.page])+'</h2></div><div class="top-actions"><div class="store-pill"><span class="dot" style="background:'+(isOpen?"#22c55e":"#fbbf24")+'"></span>'+esc(storeName)+'</div><button class="btn subtle" id="refresh-all">Refresh</button><button class="btn subtle" id="logout">Sign out</button></div></header><main class="content" id="page-content">'+renderPage()+'</main></section></div>';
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
    return '<div class="page-head"><div><h3>Orders</h3><p>Search and filter orders, print KOT and manage Rider hand-off.</p></div><span class="badge blue">'+orders.length+' loaded</span></div><div class="notice">Pickup codes are sensitive. Share a code only with the assigned Rider when they arrive at your Store. Codes are never printed on KOT.</div><div class="toolbar card"><div class="field"><label>Search orders</label><input id="order-search" type="search" placeholder="Order ID, customer phone, address, Rider…"></div><div class="field"><label>Status</label><select id="order-status-filter"><option value="all">All statuses</option><option value="placed">New / Placed</option><option value="confirmed">Accepted</option><option value="preparing">Preparing</option><option value="ready_for_pickup">Ready for pickup</option><option value="delivered">Delivered</option><option value="cancelled">Cancelled</option><option value="rejected">Rejected</option></select></div></div>'+(orders.length?'<div class="order-list">'+orders.map(orderCard).join("")+'</div>':'<div class="empty">No Store orders found.</div>');
  }
    function orderCard(order) {
    const status=String(order.status||"").toLowerCase();
    const items=Array.isArray(order.items)?order.items:[];
    const itemText=items.map(item=>esc(item.product_name||"Product")+" × "+Number(item.quantity||1)+" ("+money(item.unit_price_paise||0)+")").join(" · ");
    const riderName=order.rider_name||"";
    const riderPhone=order.rider_phone||"";
    const phone=order.customer_phone||"";
    const pickup=state.pickupCodes[String(order.id)]||order.pickup_code||"";
    const risk=assessOrderRisk(order);
    const lat=Number(order.delivery_latitude),lng=Number(order.delivery_longitude);
    const mapUrl=Number.isFinite(lat)&&Number.isFinite(lng)&&Math.abs(lat)>0&&Math.abs(lng)>0
      ? "https://www.google.com/maps/dir/?api=1&destination="+encodeURIComponent(lat+","+lng)
      : (order.customer_address?"https://www.google.com/maps/search/?api=1&query="+encodeURIComponent(order.customer_address):"");
    const searchText=[order.id,order.customer_id,phone,order.customer_address,riderName,riderPhone,itemText].join(" ").toLowerCase();
    let buttons="";
    if(status==="placed") buttons+='<button class="btn primary small" data-order-action="accept" data-id="'+esc(order.id)+'">Accept order</button><button class="btn danger small" data-order-action="reject" data-id="'+esc(order.id)+'">Reject</button>';
    if(status==="confirmed") buttons+='<button class="btn primary small" data-order-action="prepare" data-id="'+esc(order.id)+'">Start preparing</button><button class="btn danger small" data-order-action="reject" data-id="'+esc(order.id)+'">Reject</button>';
    if(status==="preparing") buttons+='<button class="btn primary small" data-order-action="ready" data-id="'+esc(order.id)+'">Mark ready for pickup</button>';
    if(status==="ready_for_pickup"&&!order.pickup_verified_at) buttons+='<button class="btn small" data-order-action="reissue" data-id="'+esc(order.id)+'">Reissue pickup code</button>';
    if(status==="ready_for_pickup"&&order.rider_accepted) buttons+='<span class="badge blue">Rider accepted</span>';
    buttons+='<button class="btn small" data-print-kot="'+esc(order.id)+'">Print KOT</button>';
    if(phone)buttons+='<a class="btn small" href="tel:'+esc(phone)+'">Call customer</a>';
    if(mapUrl)buttons+='<a class="btn small" href="'+esc(mapUrl)+'" target="_blank" rel="noreferrer">Open map</a>';
    if(riderPhone)buttons+='<a class="btn small" href="tel:'+esc(riderPhone)+'">Call Rider</a><a class="btn small" href="https://wa.me/'+esc(riderPhone.replace(/\D/g,""))+'" target="_blank" rel="noreferrer">WhatsApp Rider</a>';
    if(risk.score>=35&&!state.reportedOrderIds.has(String(order.id)))buttons+='<button class="btn danger small" data-risk-action="report" data-id="'+esc(order.id)+'">Report suspicious order</button>';
    if(state.reportedOrderIds.has(String(order.id)))buttons+='<span class="badge yellow">Reported to Admin</span>';
    if(state.safeMarkedOrderIds.has(String(order.id)))buttons+='<span class="badge green">Marked safe</span>';
    else if(risk.score>=20)buttons+='<button class="btn small" data-risk-action="safe" data-id="'+esc(order.id)+'">Mark safe</button>';
    return '<article class="order-card" data-status="'+esc(status)+'" data-search="'+esc(searchText)+'"><div class="order-top"><div><div class="order-id">Order #'+esc(order.id)+'</div><div class="order-meta">Placed: '+esc(dateText(order.created_at))+'<br>Customer: '+esc(order.customer_name||order.customer_id||"Customer")+' · '+esc(phone||"No phone")+'<br>Delivery address: '+esc(order.customer_address||"Not provided")+(riderName?"<br>Rider: "+esc(riderName)+" · "+esc(riderPhone||"No phone"):"")+'</div></div><div style="text-align:right"><span class="badge '+statusClass(status)+'">'+esc(status.replace(/_/g," "))+'</span><div style="font-size:17px;font-weight:850;margin-top:10px">'+money(order.total_paise)+'</div>'+(risk.score>=35?'<div class="badge red" style="margin-top:8px">Risk '+risk.score+'/100</div>':'')+'</div></div><div class="order-items">'+(itemText||"Items not available")+'</div>'+(pickup&&["confirmed","preparing","ready_for_pickup"].includes(status)?'<div class="pickup-panel"><strong>Store pickup code</strong><span class="pickup-code">'+esc(pickup)+'</span><button class="btn small" data-copy-code="'+esc(order.id)+'">Copy code</button><p class="small-text muted">Share only with the assigned Rider at your Store.</p></div>':'')+(risk.reasons.length?'<div class="notice warning">'+esc(risk.reasons.join(" · "))+'</div>':'')+'<div class="order-actions">'+buttons+'</div></article>';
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
    return '<div class="product-row" data-search="'+esc([p.name,p.category,p.search_keywords,p.id].join(" ").toLowerCase())+'"><img class="product-image" src="'+esc(safeImage)+'" alt=""><div><div class="product-name">'+esc(p.name)+'</div><div class="product-meta">'+esc(p.category||"Uncategorised")+' · '+money(p.price_paise)+' · Stock '+(p.stock==null?"—":Number(p.stock))+'</div><div style="margin-top:7px"><span class="badge '+(available?"green":"grey")+'">'+(available?"Available":"Hidden")+'</span> <span class="badge '+(String(p.approval_status||"").toLowerCase()==="approved"?"green":"yellow")+'">'+esc(p.approval_status||"pending")+'</span></div></div><div class="product-controls"><button class="btn small" data-edit="'+esc(p.id)+'">Edit</button><button class="btn small" data-stock-toggle="'+esc(p.id)+'">'+(available?"Hide":"Show")+'</button><button class="btn danger small" data-delete="'+esc(p.id)+'">Delete</button></div></div>';
  }
  function renderProfilePage() {
    const s=state.store||{};
    const hours=splitStoreHours(s.hours||"07:00-21:00");
    const image=String(s.image_url||"preset:grocery");
    return '<div class="page-head"><div><h3>Store profile & operating hours</h3><p>Edit public Store details, offers and delivery location.</p></div></div><div class="notice warning">Payment and payout details are not editable here. The existing payout UPI value is preserved when saving profile changes.</div><article class="card"><form id="profile-form"><div class="form-grid"><div class="field"><label>Store name</label><input name="name" maxlength="150" required value="'+esc(s.name||"")+'"></div><div class="field"><label>Contact phone</label><input name="phone" type="tel" maxlength="10" pattern="[0-9]{10}" required value="'+esc(s.phone||"")+'"></div><div class="field"><label>Category / Cuisine</label><input name="cuisine" maxlength="120" value="'+esc(s.cuisine||"")+'" placeholder="Grocery, fruits, vegetables…"></div><div class="field"><label>Customer app Store icon</label><select name="image_url"><option value="preset:grocery" '+(image==="preset:grocery"?"selected":"")+'>Grocery</option><option value="preset:vegetables" '+(image==="preset:vegetables"?"selected":"")+'>Vegetables</option><option value="preset:fruits" '+(image==="preset:fruits"?"selected":"")+'>Fruits</option><option value="preset:general" '+(image==="preset:general"?"selected":"")+'>General store</option></select></div><div class="field full"><label>Store physical address</label><textarea name="address" maxlength="500" required>'+esc(s.address||"")+'</textarea></div><div class="field"><label>Opening time</label><input name="open_time" type="time" required value="'+hours[0]+'"></div><div class="field"><label>Closing time</label><input name="close_time" type="time" required value="'+hours[1]+'"></div><div class="field"><label>Store discount (%)</label><input name="discount_percent" type="number" min="0" max="80" step="1" value="'+Number(s.store_discount_percent||0)+'"></div><div class="field"><label>Minimum order for discount (₹)</label><input name="discount_min_order" type="number" min="0" max="10000" step="0.01" value="'+Number(s.store_discount_min_order||0)+'"></div><div class="field"><label>GPS latitude</label><input name="latitude" type="number" min="-90" max="90" step="any" value="'+(s.latitude==null?"":esc(s.latitude))+'" placeholder="e.g. 26.5"></div><div class="field"><label>GPS longitude</label><input name="longitude" type="number" min="-180" max="180" step="any" value="'+(s.longitude==null?"":esc(s.longitude))+'" placeholder="e.g. 90.2"></div></div><div class="row between" style="margin-top:18px"><span class="small-text muted">Enter both GPS coordinates, or leave both blank.</span><button class="btn primary" id="save-profile" type="submit">Save Store profile</button></div></form></article><article class="card" style="margin-top:16px"><h4 class="section-title">Current Store status</h4><div class="profile-grid">'+[["Approval",s.status||"—"],["Approved",s.approved?"Yes":"No"],["Customer app visibility",(s.is_open===1||s.is_open===true||s.is_open==="1")?"Open":"Closed"],["Admin note",s.admin_note||"No Admin note"],["Store location",s.location_link||"Not configured"]].map(e=>'<div class="profile-item"><div class="label">'+esc(e[0])+'</div><div class="value">'+esc(e[1])+'</div></div>').join("")+'</div></article>';
  }
  function renderInventoryPage() {
    const products=state.products;
    const stock=p=>p.stock==null?null:Number(p.stock);
    const inStock=products.filter(p=>stock(p)==null||stock(p)>0).length;
    const low=products.filter(p=>stock(p)!=null&&stock(p)>0&&stock(p)<=5).length;
    const out=products.filter(p=>stock(p)===0).length;
    const pending=products.filter(p=>String(p.approval_status||"pending").toLowerCase()!=="approved").length;
    const rows=products.map(p=>{
      const q=stock(p),available=p.available===1||p.available===true||p.available==="1";
      const status=q===0?"out":q!=null&&q<=5?"low":q==null?"untracked":"in";
      const approval=String(p.approval_status||"pending").toLowerCase();
      const search=[p.name,p.category,p.search_keywords,p.id].join(" ").toLowerCase();
      return '<article class="inventory-row" data-stock-state="'+status+'" data-approval="'+esc(approval)+'" data-search="'+esc(search)+'"><div><strong>'+esc(p.name)+'</strong><div class="product-meta">'+esc(p.category||"Uncategorised")+' · '+money(p.price_paise)+' · <span class="badge '+(available?"green":"grey")+'">'+(available?"Visible":"Hidden")+'</span> <span class="badge '+(approval==="approved"?"green":"yellow")+'">'+esc(approval)+'</span></div>'+(p.rejection_reason?'<div class="small-text muted">Admin note: '+esc(p.rejection_reason)+'</div>':'')+'</div><div class="inventory-stock"><label>Stock units</label><input class="stock-input" type="number" min="0" max="1000000" step="1" value="'+(q==null?0:q)+'" data-stock-input="'+esc(p.id)+'"><button class="btn small primary" data-stock-save="'+esc(p.id)+'">Save stock</button><button class="btn small" data-stock-toggle="'+esc(p.id)+'">'+(available?"Hide":"Show")+'</button></div></article>';
    }).join("");
    return '<div class="page-head"><div><h3>Inventory control</h3><p>Quick stock updates, listing availability and approval visibility.</p></div><span class="badge blue">'+products.length+' products</span></div><section class="grid stats"><article class="card"><div class="stat-label">Total products</div><div class="stat-value">'+products.length+'</div></article><article class="card"><div class="stat-label">In stock</div><div class="stat-value">'+inStock+'</div></article><article class="card"><div class="stat-label">Low stock (1–5)</div><div class="stat-value">'+low+'</div></article><article class="card"><div class="stat-label">Out of stock</div><div class="stat-value">'+out+'</div></article></section><div class="toolbar card"><div class="field"><label>Search inventory</label><input id="inventory-search" type="search" placeholder="Product, category or ID…"></div><div class="field"><label>Filter</label><select id="inventory-filter"><option value="all">All products</option><option value="in">In stock</option><option value="low">Low stock</option><option value="out">Out of stock</option><option value="untracked">Stock not tracked</option><option value="pending">Awaiting Admin approval</option><option value="approved">Approved</option></select></div><div class="small-text muted">'+pending+' product(s) need Admin review. Approval/rejection controls belong to Admin.</div></div><article class="card"><h4 class="section-title">Stock list</h4>'+(rows||'<div class="empty">No products found.</div>')+'</article>';
  }
  function renderEarningsPage() {
    const data=state.earnings||{},t=data.totals||{},ledger=Array.isArray(data.ledger)?data.ledger:[];
    const filtered=ledger.filter(row=>{
      const st=String(row.ledgerStatus||"").toLowerCase();
      if(state.ledgerFilter==="settled")return row.commissionDeducted===true;
      if(state.ledgerFilter==="reversed")return st==="reversed";
      if(state.ledgerFilter==="pending")return !row.commissionDeducted&&st!=="reversed";
      return true;
    });
    return '<div class="page-head"><div><h3>Earnings overview</h3><p>Read-only settlement report from Chutki production records.</p></div><button class="btn" id="export-ledger">Export CSV</button></div><div class="notice warning">This is a read-only report. Payment, UPI and payout actions are not included or changed.</div><section class="grid stats"><article class="card"><div class="stat-label">Total orders</div><div class="stat-value">'+Number(t.totalOrderCount||0)+'</div></article><article class="card"><div class="stat-label">Delivered orders</div><div class="stat-value">'+Number(t.deliveredOrderCount||0)+'</div></article><article class="card"><div class="stat-label">Settled gross sales</div><div class="stat-value">'+money(t.grossAmountPaise||0)+'</div></article><article class="card"><div class="stat-label">Chutki commission</div><div class="stat-value">'+money(t.commissionAmountPaise||0)+'</div></article></section><section class="grid stats"><article class="card"><div class="stat-label">Store share (settled)</div><div class="stat-value">'+money(t.storeEarningPaise||0)+'</div></article><article class="card"><div class="stat-label">Orders in progress</div><div class="stat-value">'+Number(t.inProgressOrderCount||0)+'</div></article><article class="card"><div class="stat-label">Awaiting payment verification</div><div class="stat-value">'+Number(t.pendingPaymentOrderCount||0)+'</div></article><article class="card"><div class="stat-label">Reversed / cancelled</div><div class="stat-value">'+Number(t.reversedOrderCount||0)+'</div></article></section><article class="card"><div class="row between"><h4 class="section-title">Order earnings ledger ('+ledger.length+')</h4><select id="ledger-filter"><option value="all" '+(state.ledgerFilter==="all"?"selected":"")+'>All</option><option value="settled" '+(state.ledgerFilter==="settled"?"selected":"")+'>Settled</option><option value="pending" '+(state.ledgerFilter==="pending"?"selected":"")+'>Pending</option><option value="reversed" '+(state.ledgerFilter==="reversed"?"selected":"")+'>Reversed</option></select></div>'+(filtered.length?'<div class="table-wrap"><table><thead><tr><th>Order</th><th>Order status</th><th>Ledger</th><th>Gross</th><th>Commission</th><th>Store share</th></tr></thead><tbody>'+filtered.map(row=>'<tr><td><strong>'+esc(row.orderId)+'</strong><div class="small-text muted">'+esc(dateText(row.createdAt))+'</div></td><td>'+esc(String(row.orderStatus||"").replace(/_/g," "))+'</td><td><span class="badge '+(String(row.ledgerStatus||"").toLowerCase()==="reversed"?"red":row.commissionDeducted?"green":"yellow")+'">'+esc(row.ledgerStatus||"PENDING")+'</span></td><td>'+money(row.grossAmount||row.pendingGrossAmount||0)+'</td><td>'+money(row.commissionAmount||row.pendingCommissionAmount||0)+'</td><td>'+money(row.storeEarning||row.pendingStoreEarning||0)+'</td></tr>').join("")+'</tbody></table></div>':'<div class="empty">No entries match this filter.</div>')+'</article>';
  }
  function assessOrderRisk(order) {
    if(state.safeMarkedOrderIds.has(String(order.id)))return {score:0,reasons:[]};
    let score=0;const reasons=[];
    const customer=state.securityContext.customers.find(c=>String(c.id)===String(order.customer_id));
    if(customer&&String(customer.status||"").toLowerCase()==="blocked"){score+=90;reasons.push("Customer account is blocked");}
    if(state.securityPrefs.scamShieldEnabled){
      const phone=String(order.customer_phone||"").replace(/\D/g,"");
      if(phone.length!==10){score+=20;reasons.push("Customer phone is missing or not a 10-digit number");}
    }
    if(state.securityPrefs.duplicateOrderGuardEnabled){
      const phone=String(order.customer_phone||"").replace(/\D/g,"");
      const stamp=new Date(order.created_at||0).getTime();
      if(phone.length>=10&&Number.isFinite(stamp)){
        const nearby=state.orders.filter(o=>String(o.customer_phone||"").replace(/\D/g,"")===phone&&Math.abs(new Date(o.created_at||0).getTime()-stamp)<=30*60*1000);
        if(nearby.length>=3){score+=55;reasons.push("3 or more orders from this phone within 30 minutes");}
      }
    }
    return {score:Math.min(score,100),reasons:reasons};
  }
  function renderSecurityPage() {
    const risky=state.orders.map(order=>({order:order,risk:assessOrderRisk(order)})).filter(x=>x.risk.score>=35).sort((a,b)=>b.risk.score-a.risk.score);
    const customers=state.securityContext.customers.length;
    const blocked=state.securityContext.customers.filter(c=>String(c.status||"").toLowerCase()==="blocked").length;
    const prefs=state.securityPrefs;
    return '<div class="page-head"><div><h3>Security & anti-scam center</h3><p>Review suspicious orders and report them to Admin.</p></div><button class="btn" id="refresh-security">Refresh checks</button></div><div class="notice">Risk checks are warning signals, not proof of fraud. Verify unusual orders before taking action. Desktop detection preferences stay on this PC.</div><section class="grid stats"><article class="card"><div class="stat-label">Orders needing review</div><div class="stat-value">'+risky.length+'</div></article><article class="card"><div class="stat-label">Blocked customer records</div><div class="stat-value">'+blocked+'</div></article><article class="card"><div class="stat-label">Connected customer records</div><div class="stat-value">'+customers+'</div></article><article class="card"><div class="stat-label">Report actions</div><div class="stat-value">2</div><div class="stat-foot">Report suspicious / mark safe</div></article></section><section class="split"><article class="card"><h4 class="section-title">Local desktop checks</h4><label class="pref-row"><span><strong>Risk checks</strong><small>Check invalid customer phone and blocked customer status.</small></span><input type="checkbox" data-pref="scamShieldEnabled" '+(prefs.scamShieldEnabled?"checked":"")+'></label><label class="pref-row"><span><strong>Repeat-order detection</strong><small>Warn when the same phone places 3+ orders within 30 minutes.</small></span><input type="checkbox" data-pref="duplicateOrderGuardEnabled" '+(prefs.duplicateOrderGuardEnabled?"checked":"")+'></label><label class="pref-row"><span><strong>Windows notifications</strong><small>Show a system notification for newly received orders.</small></span><input type="checkbox" data-pref="desktopNotifications" '+(prefs.desktopNotifications?"checked":"")+'></label><p class="small-text muted">These are local preferences, not server-enforced fraud rules.</p></article><article class="card"><h4 class="section-title">Emergency Store control</h4><p class="muted small-text" style="line-height:1.7">Immediately close customer-app visibility using the existing Store availability service. Payment settings are not involved.</p><button class="btn danger" id="close-store-safe">Close Store immediately</button><p class="small-text muted">Current status: '+(((state.store||{}).is_open===1||(state.store||{}).is_open===true||(state.store||{}).is_open==="1")?"Open":"Closed")+'</p></article></section><article class="card"><h4 class="section-title">Orders to review</h4>'+(risky.length?'<div class="order-list">'+risky.map(x=>'<div class="risk-row"><div><strong>Order #'+esc(x.order.id)+'</strong><div class="small-text muted">Risk '+x.risk.score+'/100 · '+esc(x.risk.reasons.join(" · "))+'</div></div><div class="order-actions"><button class="btn danger small" data-risk-action="report" data-id="'+esc(x.order.id)+'">Report to Admin</button><button class="btn small" data-risk-action="safe" data-id="'+esc(x.order.id)+'">Mark verified safe</button></div></div>').join("")+'</div>':'<div class="empty">No risk flags from current local checks.</div>')+'</article>';
  }
  function renderSupportPage() {
    const list=state.feedbacks||[];
    return '<div class="page-head"><div><h3>Support & feedback</h3><p>Send feedback to Admin and view previous replies.</p></div></div><section class="split"><article class="card"><h4 class="section-title">Send feedback to Admin</h4><form id="feedback-form"><div class="field"><label>Subject</label><input name="subject" maxlength="120" required placeholder="Order issue, app problem…"></div><div class="field" style="margin-top:14px"><label>Message</label><textarea name="message" maxlength="3000" required placeholder="Describe the issue clearly. Add an order ID if relevant."></textarea></div><div class="form-actions"><button class="btn primary" type="submit" id="send-feedback">Send to Admin</button></div></form></article><article class="card"><h4 class="section-title">Feedback history ('+list.length+')</h4>'+(list.length?'<div class="feedback-list">'+list.map(f=>'<div class="feedback-item"><div class="row between"><strong>'+esc(f.subject||"Feedback")+'</strong><span class="badge '+(String(f.status||"").toLowerCase()==="resolved"?"green":"yellow")+'">'+esc(f.status||"OPEN")+'</span></div><p>'+esc(f.message||"")+'</p>'+(f.adminReply?'<div class="notice">Admin reply: '+esc(f.adminReply)+'</div>':'<div class="small-text muted">Waiting for Admin reply.</div>')+'<div class="small-text muted">'+esc(dateText(f.createdAt||f.created_at))+'</div></div>').join("")+'</div>':'<div class="empty">No feedback messages yet.</div>')+'</article></section>';
  }


  function bindPage() {
    $$(".product-image").forEach(img=>img.addEventListener("error",()=>{img.style.visibility="hidden";}));
    $$("[data-go]").forEach(b=>b.addEventListener("click",()=>{state.page=b.dataset.go;renderShell();}));
    const duty=$("#duty-toggle");
    if(duty)duty.addEventListener("click",toggleDuty);
    $$("[data-order-action]").forEach(b=>b.addEventListener("click",()=>orderAction(b.dataset.id,b.dataset.orderAction,b)));
    $$("[data-risk-action]").forEach(b=>b.addEventListener("click",()=>handleRiskAction(b.dataset.id,b.dataset.riskAction,b)));
    $$("[data-print-kot]").forEach(b=>b.addEventListener("click",()=>printKot(b.dataset.printKot)));
    $$("[data-copy-code]").forEach(b=>b.addEventListener("click",()=>copyPickupCode(b.dataset.copyCode)));
    const newProduct=$("#new-product"), cancelEdit=$("#cancel-edit");
    if(newProduct)newProduct.addEventListener("click",()=>{state.selectedProduct=null;renderShell();});
    if(cancelEdit)cancelEdit.addEventListener("click",()=>{state.selectedProduct=null;renderShell();});
    const productForm=$("#product-form");
    if(productForm)productForm.addEventListener("submit",saveProduct);
    $$("[data-edit]").forEach(b=>b.addEventListener("click",()=>{state.selectedProduct=state.products.find(p=>String(p.id)===b.dataset.edit)||null;renderShell();}));
    $$("[data-stock-toggle]").forEach(b=>b.addEventListener("click",()=>toggleAvailability(b.dataset.stockToggle,b)));
    $$("[data-delete]").forEach(b=>b.addEventListener("click",()=>deleteProduct(b.dataset.delete,b)));
    $$("[data-stock-save]").forEach(b=>b.addEventListener("click",()=>updateProductStock(b.dataset.stockSave,b)));
    const profileForm=$("#profile-form");
    if(profileForm)profileForm.addEventListener("submit",saveProfile);
    const feedbackForm=$("#feedback-form");
    if(feedbackForm)feedbackForm.addEventListener("submit",saveFeedback);
    const orderSearch=$("#order-search"), orderFilter=$("#order-status-filter");
    if(orderSearch)orderSearch.addEventListener("input",filterOrders);
    if(orderFilter)orderFilter.addEventListener("change",filterOrders);
    const productSearch=$("#product-search");
    if(productSearch)productSearch.addEventListener("input",()=>{$$(".product-row").forEach(row=>row.hidden=!row.dataset.search.includes(productSearch.value.trim().toLowerCase()));});
    const inventorySearch=$("#inventory-search"), inventoryFilter=$("#inventory-filter");
    if(inventorySearch)inventorySearch.addEventListener("input",filterInventory);
    if(inventoryFilter)inventoryFilter.addEventListener("change",filterInventory);
    const ledgerFilter=$("#ledger-filter");
    if(ledgerFilter)ledgerFilter.addEventListener("change",()=>{state.ledgerFilter=ledgerFilter.value;renderShell();});
    const exportButton=$("#export-ledger");
    if(exportButton)exportButton.addEventListener("click",exportLedgerCSV);
    const refreshSecurity=$("#refresh-security");
    if(refreshSecurity)refreshSecurity.addEventListener("click",async()=>{try{await loadSecurityContext();renderShell();}catch(e){toast(e.message||"Security data refresh failed.",true);}});
    $$("[data-pref]").forEach(input=>input.addEventListener("change",()=>setSecurityPreference(input.dataset.pref,input.checked)));
    const closeSafe=$("#close-store-safe");
    if(closeSafe)closeSafe.addEventListener("click",closeStoreSafe);
  }
  function filterOrders() {
    const q=($("#order-search")?.value||"").trim().toLowerCase();
    const status=$("#order-status-filter")?.value||"all";
    $$(".order-card").forEach(card=>{card.hidden=(q&&!card.dataset.search.includes(q))||(status!=="all"&&card.dataset.status!==status);});
  }
  function filterInventory() {
    const q=($("#inventory-search")?.value||"").trim().toLowerCase();
    const filter=$("#inventory-filter")?.value||"all";
    $$(".inventory-row").forEach(row=>{
      const searchMatch=!q||row.dataset.search.includes(q);
      const statusMatch=filter==="all"||row.dataset.stockState===filter||
        (filter==="pending"&&row.dataset.approval!=="approved")||
        (filter==="approved"&&row.dataset.approval==="approved");
      row.hidden=!searchMatch||!statusMatch;
    });
  }
  async function updateProductStock(id,button) {
    const input=$('[data-stock-input="'+CSS.escape(String(id))+'"]');
    const stock=Number(input?.value);
    if(!Number.isInteger(stock)||stock<0||stock>1000000){toast("Stock must be a whole number between 0 and 10,00,000.",true);return;}
    button.disabled=true;
    try{
      await api("/api/store/products/inventory",{method:"POST",body:{product_id:id,stock:stock}});
      const product=state.products.find(p=>String(p.id)===String(id));
      if(product)product.stock=stock;
      toast("Stock quantity saved.");renderShell();
    }catch(error){toast(error.message||"Stock update failed.",true);button.disabled=false;}
  }
  async function saveProfile(event) {
    event.preventDefault();
    const form=event.currentTarget,d=new FormData(form);
    const name=String(d.get("name")||"").trim();
    const address=String(d.get("address")||"").trim();
    const phone=String(d.get("phone")||"").replace(/\D/g,"").slice(-10);
    const open=String(d.get("open_time")||""),close=String(d.get("close_time")||"");
    const latText=String(d.get("latitude")||"").trim(),lngText=String(d.get("longitude")||"").trim();
    const pct=Number(d.get("discount_percent")),minimum=Number(d.get("discount_min_order"));
    if(!name||!address||phone.length!==10){toast("Enter Store name, address and a valid 10-digit phone number.",true);return;}
    if(!open||!close||open===close){toast("Select different opening and closing times.",true);return;}
    if(!Number.isInteger(pct)||pct<0||pct>80||!Number.isFinite(minimum)||minimum<0||minimum>10000){toast("Discount must be 0–80% and minimum order ₹0–₹10,000.",true);return;}
    if(Boolean(latText)!==Boolean(lngText)){toast("Enter both GPS coordinates or leave both blank.",true);return;}
    const lat=latText===""?null:Number(latText),lng=lngText===""?null:Number(lngText);
    if(lat!==null&&(!Number.isFinite(lat)||lat< -90||lat>90)){toast("Invalid GPS latitude.",true);return;}
    if(lng!==null&&(!Number.isFinite(lng)||lng< -180||lng>180)){toast("Invalid GPS longitude.",true);return;}
    const current=state.store||{};
    const locationLink=lat===null?(current.location_link||""):"https://www.google.com/maps?q="+lat+","+lng;
    const payload={name:name,address:address,phone:phone,cuisine:String(d.get("cuisine")||"").trim(),upi_id:String(current.upi_id||""),hours:open+"-"+close,image_url:String(d.get("image_url")||"preset:grocery"),location_link:locationLink,store_discount_percent:pct,store_discount_min_order:minimum};
    if(lat!==null){payload.latitude=lat;payload.longitude=lng;}
    const button=$("#save-profile");if(button){button.disabled=true;button.textContent="Saving…";}
    try{
      await api("/api/store/profile",{method:"PUT",body:payload});
      await loadStoreProfile();toast("Store profile, offers, hours and location saved.");renderShell();
    }catch(error){toast(error.message||"Store profile save failed.",true);if(button){button.disabled=false;button.textContent="Save Store profile";}}
  }
  async function saveFeedback(event) {
    event.preventDefault();
    const form=event.currentTarget,d=new FormData(form);
    const subject=String(d.get("subject")||"").trim(),message=String(d.get("message")||"").trim();
    if(!subject||!message){toast("Enter a subject and message.",true);return;}
    const button=$("#send-feedback");if(button){button.disabled=true;button.textContent="Sending…";}
    try{
      await api("/api/store/feedback",{method:"POST",body:{subject:subject,message:message}});
      await loadFeedback();toast("Feedback sent to Admin.");renderShell();
    }catch(error){toast(error.message||"Feedback could not be sent.",true);if(button){button.disabled=false;button.textContent="Send to Admin";}}
  }
  async function loadEarnings() {
    const data=await api("/api/store/earnings");
    state.earnings=data||null;
  }
  async function loadSecurityContext() {
    const data=await api("/api/store/security-context");
    state.securityContext={customers:Array.isArray(data.customers)?data.customers:[],riders:Array.isArray(data.riders)?data.riders:[]};
  }
  async function loadFeedback() {
    const data=await api("/api/store/feedback");
    state.feedbacks=Array.isArray(data.feedbacks)?data.feedbacks:[];
  }
  async function setSecurityPreference(key,value) {
    if(!Object.prototype.hasOwnProperty.call(state.securityPrefs,key))return;
    state.securityPrefs[key]=Boolean(value);
    try{localStorage.setItem("chutki_store_pc_security",JSON.stringify(state.securityPrefs));}catch(_){}
    if(key==="desktopNotifications"&&value&&"Notification" in window&&Notification.permission==="default"){
      try{await Notification.requestPermission();}catch(_){}
      if(Notification.permission!=="granted")state.securityPrefs.desktopNotifications=false;
    }
    renderShell();
  }
  async function handleRiskAction(id,action,button) {
    const order=state.orders.find(o=>String(o.id)===String(id));if(!order)return;
    button.disabled=true;
    try{
      if(action==="report"){
        const risk=assessOrderRisk(order);
        const reason=window.prompt("Reason for reporting this order to Admin:",risk.reasons.join(" · ")||"Suspicious order; please review");
        if(reason===null){button.disabled=false;return;}
        if(!reason.trim()){toast("Enter a report reason.",true);button.disabled=false;return;}
        const result=await api("/api/store/security/report",{method:"POST",body:{order_id:String(id),customer_id:String(order.customer_id||""),phone:String(order.customer_phone||""),reason:reason.trim(),risk_score:risk.score}});
        state.reportedOrderIds.add(String(id));toast("Security report sent to Admin. Reference: "+String(result.reportId||"submitted"));
      }else{
        await api("/api/store/security/clear",{method:"POST",body:{order_id:String(id)}});
        state.safeMarkedOrderIds.add(String(id));state.reportedOrderIds.delete(String(id));toast("Order marked as verified safe.");
      }
      await loadSecurityContext();renderShell();
    }catch(error){toast(error.message||"Security action failed.",true);button.disabled=false;}
  }
  async function closeStoreSafe() {
    if(!window.confirm("Close this Store in the customer app now?"))return;
    const button=$("#close-store-safe");if(button)button.disabled=true;
    try{
      const result=await api("/api/store/open-status",{method:"POST",body:{is_open:false}});
      state.store.is_open=result.is_open===true||result.is_open===1?1:0;
      toast("Store is closed in customer app.");renderShell();
    }catch(error){toast(error.message||"Could not close Store.",true);if(button)button.disabled=false;}
  }
  function exportLedgerCSV() {
    const rows=(state.earnings&&Array.isArray(state.earnings.ledger))?state.earnings.ledger:[];
    const headers=["Order ID","Order status","Payment status","Ledger status","Gross amount paise","Commission paise","Store share paise","Created at"];
    const csv=[headers].concat(rows.map(r=>[r.orderId,r.orderStatus,r.paymentStatus,r.ledgerStatus,r.grossAmount||r.pendingGrossAmount||0,r.commissionAmount||r.pendingCommissionAmount||0,r.storeEarning||r.pendingStoreEarning||0,r.createdAt]))
      .map(row=>row.map(value=>'"'+String(value==null?"":value).replace(/"/g,'""')+'"').join(",")).join("\r\n");
    const blob=new Blob([csv],{type:"text/csv;charset=utf-8"});
    const url=URL.createObjectURL(blob),a=document.createElement("a");
    a.href=url;a.download="chutki-store-earnings-ledger.csv";document.body.appendChild(a);a.click();a.remove();URL.revokeObjectURL(url);
    toast("Earnings CSV exported.");
  }
  function printKot(id) {
    const order=state.orders.find(o=>String(o.id)===String(id));if(!order)return;
    const items=Array.isArray(order.items)?order.items:[];
    const html='<!doctype html><html><head><title>KOT '+esc(order.id)+'</title><style>body{font:14px Arial;padding:20px;color:#000}h1,h2{text-align:center}table{width:100%;border-collapse:collapse}td,th{border-bottom:1px solid #ddd;padding:9px;text-align:left}.total{font-weight:bold}</style></head><body><h1>'+esc(state.store?.name||"Chutki Store")+'</h1><h2>KITCHEN ORDER TICKET</h2><hr><strong>Order #'+esc(order.id)+'</strong><p>'+esc(dateText(order.created_at))+'</p><p>Customer: '+esc(order.customer_name||order.customer_id||"Customer")+'<br>Phone: '+esc(order.customer_phone||"—")+'</p><p>Address: '+esc(order.customer_address||"—")+'</p><hr><table><thead><tr><th>Item</th><th>Qty</th></tr></thead><tbody>'+items.map(i=>'<tr><td>'+esc(i.product_name||"Product")+'</td><td>'+Number(i.quantity||1)+'</td></tr>').join("")+'</tbody></table><hr><p>Status: '+esc(order.status||"")+'</p><p class="total">Pickup code is not printed on the KOT.</p><script>window.onload=function(){window.print();};<\/script></body></html>';
    const frame=document.createElement("iframe");
    frame.setAttribute("aria-hidden","true");
    frame.style.position="fixed";frame.style.width="1px";frame.style.height="1px";frame.style.opacity="0";frame.style.border="0";frame.style.right="0";frame.style.bottom="0";
    document.body.appendChild(frame);
    frame.onload=()=>{try{frame.contentWindow.focus();frame.contentWindow.print();}catch(error){toast("KOT print could not start: "+error.message,true);}setTimeout(()=>frame.remove(),500);};
    frame.srcdoc=html;
  }
  async function copyPickupCode(id) {
    const order=state.orders.find(o=>String(o.id)===String(id));
    const code=state.pickupCodes[id]||(order&&order.pickup_code)||"";
    if(!code){toast("Pickup code is not available.",true);return;}
    try{await navigator.clipboard.writeText(String(code));toast("Pickup code copied. Share only with the assigned Rider.");}
    catch(_){window.prompt("Copy this Store pickup code. Share it only with the assigned Rider:",String(code));}
  }

  async function loadOrders() {
    const data=await api("/api/store/orders");
    const next=Array.isArray(data.orders)?data.orders:[];
    if(state.primedOrders){
      next.filter(o=>String(o.status||"").toLowerCase()==="placed"&&!state.seenOrderIds.has(String(o.id))).forEach(notifyNewOrder);
    }
    state.orders=next;
    state.orders.sort((a,b)=>new Date(b.created_at||0)-new Date(a.created_at||0));
    state.orders.forEach(o=>{if(o.pickup_code)state.pickupCodes[String(o.id)]=o.pickup_code;});
    state.seenOrderIds=new Set(state.orders.map(o=>String(o.id)));
  }
  function notifyNewOrder(order) {
    toast("New order received: #"+String(order.id).slice(-8));
    if(state.securityPrefs.desktopNotifications&&"Notification" in window&&Notification.permission==="granted"){
      try{new Notification("New Chutki Store order",{body:"Order #"+String(order.id).slice(-8)+" · "+money(order.total_paise)});}catch(_){}
    }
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
      const results=await Promise.allSettled([loadOrders(),loadProducts(),loadStoreProfile(),loadEarnings(),loadSecurityContext(),loadFeedback()]);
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
    state.seenOrderIds=new Set(state.orders.map(o=>String(o.id)));
    state.primedOrders=true;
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
      if(action==="ready"||action==="reissue") result=await api("/api/store/orders/ready-for-pickup",{method:"POST",body:{order_id:id}});
      if(action==="reject") result=await api("/api/store/orders/reject",{method:"POST",body:{order_id:id,reason:rejectReason}});
      if(result&&result.pickup_code) {
        state.pickupCodes[String(id)]=result.pickup_code;
        toast("Pickup code issued. Share only with the assigned Rider at your Store.");
      } else toast(action==="accept"?"Order accepted.":action==="prepare"?"Preparation started.":(action==="ready"||action==="reissue")?"Order marked ready for pickup.":"Order rejected.");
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
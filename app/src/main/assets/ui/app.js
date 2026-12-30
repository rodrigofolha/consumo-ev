/* Telas do Consumo EV. Conversa com o Android pelo objeto Nativo e lê os arquivos em /dados. */
(function () {
'use strict';
const D = window.Dados, N = window.Nativo;
const $ = s => document.querySelector(s);
const tela = $('#tela'), abas = $('#abas'), folha = $('#folha');

/* ---------- formatação ---------- */
const nfs = {};
const nf = (v, d = 0) => (nfs[d] = nfs[d] || new Intl.NumberFormat('pt-BR', { minimumFractionDigits: d, maximumFractionDigits: d })).format(v);
const reais = v => 'R$\u00a0' + nf(v, 2);
const km = v => nf(v, v < 100 ? 1 : 0) + ' km';
const pct = v => v === null || v === undefined ? '?' : nf(v) + '%';
const hh = t => new Date(t).toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' });
const esc = s => String(s === null || s === undefined ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const maius = s => s.charAt(0).toUpperCase() + s.slice(1);
const plural = (n, um, varios) => n + ' ' + (n === 1 ? um : varios);
const lerNum = s => { const t = String(s).trim().replace(/\s|R\$/g, ''); if (!t) return null; const v = +(t.includes(',') ? t.replace(/\./g, '').replace(',', '.') : t); return isFinite(v) ? v : NaN; };
const duracao = ms => { const m = Math.max(1, Math.round(ms / D.MIN)); return m < 60 ? m + ' min' : Math.floor(m / 60) + ' h' + (m % 60 ? ' ' + (m % 60) + ' min' : ''); };
function dia(t, longo) {
  const d = new Date(t), h = new Date(), z = x => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
  const n = Math.round((z(h) - z(d)) / 86400000);
  if (!longo && n === 0) return 'Hoje';
  if (!longo && n === 1) return 'Ontem';
  const o = { weekday: longo ? 'long' : 'short', day: 'numeric', month: 'long' };
  if (d.getFullYear() !== h.getFullYear()) o.year = 'numeric';
  return maius(d.toLocaleDateString('pt-BR', o).replace('.', ''));
}
const curta = t => new Date(t).toLocaleDateString('pt-BR', { day: 'numeric', month: 'short' }).replace('.', '');
function datas(a, b, mes = 'long') {
  const x = new Date(a), y = new Date(b), f = (d, o) => d.toLocaleDateString('pt-BR', o).replace('.', '');
  if (x.toDateString() === y.toDateString()) return f(x, { day: 'numeric', month: mes });
  if (x.getMonth() === y.getMonth() && x.getFullYear() === y.getFullYear()) return x.getDate() + ' a ' + f(y, { day: 'numeric', month: mes });
  return f(x, { day: 'numeric', month: mes }) + ' a ' + f(y, { day: 'numeric', month: mes });
}
const haQuanto = t => { const m = Math.round((Date.now() - t) / D.MIN); return m < 1 ? 'agora' : m < 60 ? `há ${m} min` : m < 1440 ? `há ${Math.floor(m / 60)} h` : `há ${plural(Math.floor(m / 1440), 'dia', 'dias')}`; };

/* ---------- ícones ---------- */
const ic = (p, extra = '') => `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" ${extra}>${p}</svg>`;
const I = {
  carro: ic('<path d="M5 11.5 7 6.6A2 2 0 0 1 8.9 5.3h6.2a2 2 0 0 1 1.9 1.3l2 4.9M4 11.5h16v6H4zM6.5 17.5v2M17.5 17.5v2M7.5 14.5h.01M16.5 14.5h.01"/>'),
  custos: ic('<circle cx="12" cy="12" r="9"/><path d="M14.9 9.3c-.5-1-1.6-1.5-2.9-1.5-1.6 0-2.9.8-2.9 2.1 0 2.9 5.9 1.4 5.9 4.3 0 1.3-1.3 2.1-3 2.1-1.4 0-2.6-.6-3.1-1.7M12 6v1.8M12 16.3V18"/>'),
  diario: ic('<path d="M7 3 4 21M17 3l3 18M12 4v3M12 10.5v3M12 17v3"/>'),
  consumo: ic('<path d="M4 4v16h16"/><circle cx="9" cy="14" r="1.6"/><circle cx="13" cy="9.5" r="1.6"/><circle cx="18" cy="6" r="1.6"/>'),
  ajustes: ic('<path d="M4 7h9M17 7h3M4 17h3M11 17h9"/><circle cx="15" cy="7" r="2"/><circle cx="9" cy="17" r="2"/>'),
  atualizar: ic('<path d="M20 11a8 8 0 1 0-1.6 6M20 5v6h-6"/>'),
  volta: ic('<path d="m14 6-6 6 6 6"/>'), baixo: ic('<path d="m5 9 7 7 7-7"/>'),
  gps: ic('<circle cx="12" cy="12" r="7"/><circle cx="12" cy="12" r="1.5" fill="currentColor"/><path d="M12 2v3M12 19v3M2 12h3M19 12h3"/>'),
  raio: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M13.5 2 5 13.5h5.5L9.5 22 19 9.8h-6z"/></svg>',
};

/* ---------- estado ---------- */
const guarda = (k, padrao) => { try { const v = N.ler(k); return v ? JSON.parse(v) : padrao; } catch (e) { return padrao; } };
const grava = (k, v) => N.gravar(k, JSON.stringify(v));
let est = JSON.parse(N.estado());
let viagens = [], recargas = [], itens = [], diario = [], aoVivo = null, carregou = false, versao = null;
let prefs = Object.assign({ unidade: 'kwh', tarifa: null, litro: null, kml: null, fatura: null }, guarda('prefs', {}));
let grupos = guarda('grupos', []), lugares = guarda('lugares', []), geo = guarda('geo', {}), dispensados = guarda('dispensados', []), gastos = guarda('gastos', []);
let rota = { tela: 'carro' }, pilha = [], abertos = new Set(), marcando = null, periodo = 90, conta = null, lendo = false, total = false;
const pedidos = new Set();
const cap = () => est.cfg.capacidade;

/* Consumo na unidade escolhida. */
const unid = () => prefs.unidade === 'kwh' ? 'kWh/100 km' : 'km/kWh';
const converte = k => prefs.unidade === 'kwh' ? k : (k > 0 ? 100 / k : null);
const consumo = (kwh, kms) => kwh > 0 && kms > 0 ? converte(kwh / kms * 100) : null;
function consumoTexto(v) {
  const kms = v.tipo === 'grupo' ? v.kmMedido : v.km;
  if (v.gasto === null) return { sem: 'sem leitura da bateria' };
  if (v.gasto < 2) return { sem: 'curta demais para medir' };
  const c = consumo(v.kwh, kms);
  return v.gasto < 10 ? { txt: '≈' + nf(c, prefs.unidade === 'kwh' ? 0 : 1), aprox: true } : { txt: nf(c, 1) };
}

const resumoTexto = vs => vs.length ? consumoTexto({ tipo: 'viagem', gasto: D.soma(vs, v => v.gasto), kwh: D.soma(vs, v => v.kwh), km: D.soma(vs, v => v.km) }).txt || null : null;

async function carregar() {
  const pega = async u => { const r = await fetch(u); return r.ok ? r.text() : ''; };
  const [bruto, lista] = await Promise.all([pega('/dados/trajetos'), pega('/dados/gravacoes')]);
  const vs = []; aoVivo = null;
  for (const parte of bruto.split('\u001e').filter(x => x.trim())) {
    const q = parte.indexOf('\n'), nome = parte.slice(0, q).trim(), am = D.lerTrajeto(parte.slice(q + 1));
    const v = D.montarViagem(nome, nome, am, 'monitor');
    if (nome === est.monitor.arquivo) aoVivo = v || (am.length ? { km: 0, t0: am[0].t, t1: am[am.length - 1].t, soc0: am[0].soc, soc1: am[am.length - 1].soc, gasto: 0, kwh: 0 } : null);
    else if (v) vs.push(v);
  }
  const nomes = lista ? JSON.parse(lista) : [];
  const gs = [];
  for (const n of nomes) if (n !== est.gravacao.arquivo) gs.push(D.lerGravacao(n, await pega('/dados/arquivo/' + encodeURIComponent(n))));
  viagens = D.juntar(vs, gs);
  recalcular();
  carregou = true;
}
function recalcular() {
  recargas = JSON.parse(N.recargas()).map(D.montarRecarga);
  itens = [...viagens, ...recargas];
  D.calcularEnergia(aoVivo && aoVivo.id ? [...itens, aoVivo] : itens, cap(), prefs.tarifa);
  diario = D.montarDiario(itens, grupos);
}
const achar = id => itens.find(i => i.id === id) || diario.find(i => i.id === id);

/* ---------- lugares ---------- */
function lugar(p, amplo) {
  if (!p || p.lat === null || p.lat === undefined) return null;
  const meu = lugares.find(l => D.distanciaM(l, p) < 180);
  if (meu) return meu.nome;
  const k = p.lat.toFixed(3) + ',' + p.lon.toFixed(3), g = geo[k];
  if (g) return amplo ? (g.cidade || g.bairro || g.rua) : (g.bairro || g.rua || g.cidade);
  if (!pedidos.has(k) && pedidos.size < 60) { pedidos.add(k); N.endereco(k, p.lat, p.lon); }
  return null;
}
const cidade = p => { if (!p || p.lat === null) return null; const g = geo[p.lat.toFixed(3) + ',' + p.lon.toFixed(3)]; return g ? g.cidade : null; };
function pontas(v) {
  const a = v.tipo === 'grupo' ? v.viagens[0].de : v.de, b = v.tipo === 'grupo' ? v.viagens[v.viagens.length - 1].ate : v.ate;
  const ca = cidade(a), cb = cidade(b), amplo = ca && cb && ca !== cb && v.km > 25;
  return [lugar(a, amplo), lugar(b, amplo)];
}
/* A cidade que mais aparece nas viagens: fora dela, a recarga mostra a cidade em vez do bairro. */
function cidadeBase() {
  const n = {};
  viagens.forEach(v => [v.de, v.ate].forEach(p => { const c = cidade(p); if (c) n[c] = (n[c] || 0) + 1; }));
  return Object.keys(n).sort((a, b) => n[b] - n[a])[0] || null;
}
const nomeRecarga = r => { if (r.lugar) return r.lugar; const c = cidade(r); return lugar(r, !!c && c !== cidadeBase()); };

/* ---------- trilho da bateria ---------- */
const clampa = v => Math.max(0, Math.min(100, v));
function trilho(segs, extra = '') {
  const n = segs.length, d = segs.map((s, i) => {
    const y0 = 100 - i * 100 / n, y1 = 100 - (i + 1) * 100 / n;
    return s.s0 === null || s.s1 === null ? '' : `<path class="l-${s.c}" d="M${clampa(s.s0)} ${y0}L${clampa(s.s1)} ${y1}"/>`;
  }).join('');
  return `<div class="trilho"><svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">${d}</svg>${extra}</div>`;
}
function segsDoGrupo(g) {
  const out = [];
  g.itens.forEach((it, i) => {
    if (i && g.itens[i - 1].soc1 !== it.soc0) out.push({ s0: g.itens[i - 1].soc1, s1: it.soc0, c: 'parado' });
    out.push({ s0: it.soc0, s1: it.soc1, c: it.tipo });
  });
  return out;
}

/* ---------- diário ---------- */
function htmlPlaca() {
  const c = est.carro, r = D.ritmo(viagens);
  const estado = c.carregando ? 'Carregando' : est.monitor.andando || c.ligado ? 'Ligado' : c.ligado === false ? 'Desligado' : 'Carro';
  const meu = r.kmPorPonto && c.soc !== null ? `<b class="n">${nf(r.kmPorPonto * c.soc)}<small>km</small></b>` : `<em>aparece depois de<br>40 km de viagens</em>`;
  return `<section class="placa" aria-label="Situação do carro"><div class="placa-in">
    <div class="dest"><span>Bateria</span><b class="n">${c.soc === null ? '?' : nf(c.soc)}<small>%</small></b></div>
    <div class="dest"><span>Pelo seu consumo</span>${meu}</div>
    <div class="dest menor"><span>Pelo painel do carro</span><b class="n">${c.autonomia === null ? '?' : nf(c.autonomia)}<small>km</small></b></div>
    <div class="pe"><span>${estado}${c.atualizado ? `, dados de ${haQuanto(c.atualizado).replace('há ', '')}${haQuanto(c.atualizado) === 'agora' ? '' : ' atrás'}` : ''}</span>
    <button data-a="atualizar" class="${lendo ? 'girando' : ''}" aria-label="Ler o carro agora">${I.atualizar}</button></div></div></section>`;
}
function htmlAdvertencia() {
  const p = est.permissoes;
  const w = (t, a, b) => `<div class="adv"><p>${t}</p><button data-a="${a}">${b}</button></div>`;
  if (est.carro.erro) return /expirou|recusad/i.test(est.carro.erro) ? w('A sessão da Geely expirou. Sem entrar de novo, as viagens não são anotadas.', 'conectar', 'Entrar') : w('O app não está conseguindo ler o carro. Ele continua tentando.', 'conta', 'Ver detalhes');
  if (!est.monitor.ligado) return w('O registro automático está desligado. As viagens não estão sendo anotadas.', 'monitor', 'Ligar');
  if (!p.bateria) return w('O Android pode pausar o registro para economizar bateria.', 'segundoplano', 'Liberar');
  if (!p.alarmes) return w('Falta permitir alarmes para o registro não atrasar.', 'segundoplano', 'Permitir');
  return '';
}
function htmlAgora() {
  let h = '';
  const c = est.carro, m = est.monitor, g = est.gravacao;
  if (m.andando && aoVivo) {
    const cons = aoVivo.gasto >= 2 && aoVivo.id ? consumoTexto(aoVivo) : null;
    const silencio = c.atualizado ? (Date.now() - c.atualizado) / D.MIN : 0;
    h += `<section class="agora"><h2>Em viagem desde ${hh(aoVivo.t0)}</h2><div class="valores n">
      <div><b>${nf(aoVivo.km, 1)}</b>km</div><div><b>${pct(aoVivo.soc1)}</b>saiu com ${pct(aoVivo.soc0)}</div>
      ${cons && cons.txt ? `<div><b>${cons.txt}</b>${unid()}</div>` : ''}</div>
      ${silencio > 6 ? `<p class="nota">Sem sinal do carro há ${duracao(silencio * D.MIN)}. A viagem continua aberta.</p>` : ''}</section>`;
  }
  if (m.recarga) h += `<section class="agora rec"><h2>Carregando${lugar(c) ? ' em ' + esc(lugar(c)) : ''}</h2><div class="valores n"><div><b>${pct(m.recarga.soc1)}</b>começou com ${pct(m.recarga.soc0)}</div>
      <div><b>${nf((m.recarga.soc1 - m.recarga.soc0) / 100 * cap(), 1)}</b>kWh, estimados</div></div></section>`;
  if (g.ativa) h += `<section class="agora"><h2>Gravando o percurso pelo GPS</h2><div class="valores n"><div><b>${nf(g.km, 1)}</b>km</div>
      <div><b>${g.velocidade === null ? '?' : nf(g.velocidade)}</b>km/h</div><div><b>${g.altitude === null ? '?' : nf(g.altitude)}</b>m de altitude</div></div>
      ${g.mensagem ? `<p class="nota">${esc(g.mensagem)}</p>` : ''}
      ${est.conta.pronta ? '' : `<button class="bt largo" data-a="anotar">Anotar a bateria do painel</button>`}
      <button class="bt parar largo" data-a="gravar">Parar gravação</button></section>`;
  return h;
}
function htmlConsumo(v) {
  const c = consumoTexto(v);
  return `<div class="cons n">${c.txt || ''}${c.sem ? `<small>${c.sem}</small>` : ''}</div>`;
}
function htmlViagem(v, cls = '') {
  const [a, b] = pontas(v);
  return `<button class="item viagem ${cls}" data-a="item" data-id="${esc(v.id)}">${trilho([{ s0: v.soc0, s1: v.soc1, c: 'viagem' }])}<div class="corpo"><div class="linha">
    <div class="par-local"><span class="n">${hh(v.t0)}</span><span>${esc(a || 'Saída')}</span><span class="n">${hh(v.t1)}</span><span>${esc(b || 'Chegada')}</span></div>${htmlConsumo(v)}</div>
    <div class="dados n"><span>${km(v.km)}</span>${v.soc0 !== null ? `<span>${nf(v.soc0)} → ${pct(v.soc1)}</span>` : ''}${v.custo !== null && v.custo !== undefined ? `<span>${reais(v.custo)}</span>` : ''}</div></div></button>`;
}
function htmlRecarga(r, cls = '') {
  const n = nomeRecarga(r);
  return `<button class="item recarga ${cls}" data-a="item" data-id="${esc(r.id)}">${trilho([{ s0: r.soc0, s1: r.soc1, c: 'recarga' }])}<div class="corpo"><div class="linha">
    <h3><span class="serv">${I.raio}</span>${esc(n || 'Recarga')}</h3>${r.valor === null ? '<span class="pede">Informar valor</span>' : `<span class="valor n">${r.valor === 0 ? 'Grátis' : reais(r.valor)}</span>`}</div>
    <div class="dados n"><span>${hh(r.t0)} a ${hh(r.t1)}</span><span>${nf(r.soc0)} → ${pct(r.soc1)}</span>${r.kwhMedido || r.kwh ? `<span>${nf(r.kwhMedido || r.kwh, 1)} kWh</span>` : ''}</div></div></button>`;
}
function htmlGrupo(g, cls = '') {
  const ab = abertos.has(g.id);
  const nr = g.recargas.length;
  let h = `<div class="item grupo ${cls}">${trilho(segsDoGrupo(g))}<div class="corpo"><button class="largo" data-a="item" data-id="${esc(g.id)}"><div class="linha"><h3>${esc(g.nome)}</h3>${htmlConsumo(g)}</div>
    <div class="dados n"><span>${datas(g.t0, g.t1, 'short')}</span><span>${km(g.km)}</span>${g.custo !== null ? `<span>${reais(g.custo)}</span>` : ''}</div></button>
    <button class="abre" data-a="abrir" data-id="${esc(g.id)}" aria-expanded="${ab}">${plural(g.viagens.length, 'trecho', 'trechos')}${nr ? ' e ' + plural(nr, 'recarga', 'recargas') : ''}${I.baixo}</button></div></div>`;
  if (ab) {
    const its = g.itens.slice().reverse();
    its.forEach((it, i) => { h += (i ? elo(it, its[i - 1]) : '') + (it.tipo === 'viagem' ? htmlViagem(it, 'sub') : htmlRecarga(it, 'sub')); });
  }
  return h;
}
/* Ligação no trilho entre um item (mais antigo, embaixo) e o seguinte (em cima). */
function elo(antigo, novo, titulo) {
  const s1 = novo ? novo.soc0 : (est.carro.soc === null ? antigo.soc1 : est.carro.soc);
  const falta = D.recargaFaltando(antigo, novo);
  const ponto = !novo && s1 !== null ? `<i class="agora-ponto" style="left:${clampa(s1)}%"></i>` : '';
  let h = '';
  if (falta && !marcando) h += `<div class="elo falta">${trilho([{ s0: falta.soc0, s1: falta.soc1, c: 'falta' }], titulo ? '' : ponto)}<p>A bateria subiu de ${nf(falta.soc0)} para ${pct(falta.soc1)} aqui.</p>
    <button class="txt azul" data-a="novarecarga" data-t0="${falta.t0}" data-t1="${falta.t1}" data-s0="${falta.soc0}" data-s1="${falta.soc1}">Registrar esta recarga</button></div>`;
  const de = falta ? s1 : antigo.soc1;
  const base = `<div class="elo ${titulo ? 'dia' : ''} ${novo ? '' : 'primeiro'}">${trilho([{ s0: de, s1, c: falta ? 'parado' : 'parado' }], ponto)}${titulo ? `<h3>${titulo}</h3>` : ''}</div>`;
  return titulo ? h + '' : (falta ? h : base);
}
function htmlLista() {
  if (!diario.length) {
    if (!carregou) return '';
    return `<div class="vazio"><h2>O diário começa na próxima viagem</h2><p>${est.monitor.ligado ? 'Dirija normalmente. Quando o carro parar, a viagem aparece aqui com distância, bateria e consumo.' : 'Ligue o registro automático e dirija normalmente. As viagens aparecem aqui sozinhas.'}</p></div>`;
  }
  let h = '', mesAtual = null, diaAtual = null, novo = null;
  const porMes = {};
  const chave = t => { const d = new Date(t); return d.getFullYear() * 12 + d.getMonth(); };
  const sug = marcando ? null : D.sugerirGrupo(diario, dispensados);
  itens.forEach(i => { (porMes[chave(i.t1)] = porMes[chave(i.t1)] || []).push(i); });
  diario.forEach((it, i) => {
    const m = chave(it.t1), d = new Date(it.t1).toDateString();
    let titulo = null;
    if (m !== mesAtual) {
      const doMes = porMes[m] || [], vs = doMes.filter(x => x.tipo === 'viagem'), sabe = vs.filter(v => v.gasto !== null);
      const pago = D.soma(doMes.filter(x => x.tipo === 'recarga'), r => r.valor), c = resumoTexto(sabe);
      const dt = new Date(it.t1), nome = maius(dt.toLocaleDateString('pt-BR', { month: 'long' })) + (dt.getFullYear() !== new Date().getFullYear() ? ' de ' + dt.getFullYear() : '');
      if (mesAtual !== null) h += '</div>';
      h += `<div class="mes"><div><h2>${nome}</h2><p class="n">${km(D.soma(vs, v => v.km))}${pago ? ` e ${reais(pago)} em recargas` : ''}</p></div>${c ? `<div class="med n"><b>${c}</b><p>${unid()}</p></div>` : ''}</div>`;
      if (mesAtual === null) h += `<div class="bloco" style="margin-top:0"><div class="escala n" aria-hidden="true"><span>0</span><span>100%</span></div></div>`;
      h += '<div class="lista">';
      mesAtual = m; diaAtual = null;
    }
    if (d !== diaAtual) { titulo = dia(it.t1); diaAtual = d; }
    h += elo(it, novo);
    if (titulo) h += `<div class="elo dia">${trilho([{ s0: it.soc1, s1: it.soc1, c: 'parado' }])}<h3>${titulo}</h3></div>`;
    if (sug && sug[sug.length - 1] === it) h += htmlSugestao(sug);
    const cls = [i === diario.length - 1 ? 'ultimo' : '', marcando && noIntervalo(it) ? 'sel' : ''].join(' ');
    h += it.tipo === 'viagem' ? htmlViagem(it, cls) : it.tipo === 'recarga' ? htmlRecarga(it, cls) : htmlGrupo(it, cls);
    novo = it;
  });
  return h + '</div>';
}
/* Convite para agrupar, no próprio diário, logo acima dos trechos que combinam. */
function htmlSugestao(s) {
  const vs = s.filter(i => i.tipo === 'viagem'), u = s[s.length - 1];
  return `<div class="elo falta">${trilho([{ s0: u.soc1, s1: u.soc1, c: 'parado' }])}<p>Estes ${vs.length} trechos, com ${km(D.soma(vs, v => v.km))}, parecem uma viagem só.</p>
    <div class="lado"><button class="txt" data-a="agrupar" data-de="${s[0].t0}" data-ate="${u.t1}">Agrupar</button><button class="txt fraco" data-a="dispensar" data-id="${esc(vs[0].id)}">Agora não</button></div></div>`;
}
const convite = () => `<div class="vazio"><h2>Conecte a conta Geely</h2><p>O app lê a bateria e o odômetro pela mesma nuvem do aplicativo da Geely e anota cada viagem e recarga sozinho. Você não precisa levar o celular no carro.</p>
      <button class="bt forte largo" data-a="conectar">Conectar conta</button></div>`;
const htmlAlerta = () => est.conta.pronta ? htmlAdvertencia() : `<div class="adv" style="margin-top:14px"><p>Conta Geely desconectada. O registro automático está parado.</p><button data-a="conectar">Conectar</button></div>`;
function telaDiario() {
  if (!est.conta.pronta && !diario.length && carregou) return convite();
  const podeAgrupar = diario.length > 1;
  return `${marcando ? '' : `<div class="titulo com-acao"><h1>Diário</h1><button class="txt azul" data-a="novarecarga">Nova recarga</button></div>${htmlAlerta()}`}
    <div class="${marcando ? 'marcando' : ''}">${htmlLista()}</div>
    ${!marcando && podeAgrupar ? `<div class="pe-acoes"><button class="txt" data-a="marcar">Agrupar viagens</button></div>` : ''}
    ${marcando ? htmlRodape() : ''}`;
}

/* ---------- carro: como ele está agora e até onde vai ---------- */
function telaCarro() {
  if (!est.conta.pronta && !diario.length && carregou) return convite();
  const c = est.carro, ini = D.cicloDe(Date.now(), 1).ini, doMes = viagens.filter(v => v.t1 >= ini), kmMes = D.soma(doMes, v => v.km);
  const mes = new Date().toLocaleDateString('pt-BR', { month: 'long' }), aqui = lugar(c);
  const uv = viagens.slice().sort((a, b) => b.t1 - a.t1)[0], ur = recargas.slice().sort((a, b) => b.t1 - a.t1)[0];
  return `<div id="topo-vivo">${htmlVivo()}</div>
    <div class="acoes ${est.gravacao.ativa ? '' : 'par'}">${est.gravacao.ativa ? '' : `<button class="bt" data-a="gravar">${I.gps}Gravar percurso</button>`}<button class="bt largo" data-a="novarecarga"><svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M13.5 2 5 13.5h5.5L9.5 22 19 9.8h-6z"/></svg>Nova recarga</button></div>
    <dl class="ficha">${linha('Odômetro', c.odo === null ? null : nf(c.odo) + ' km')}${linha('Rodados em ' + mes, doMes.length ? km(kmMes) : null, plural(doMes.length, 'viagem', 'viagens'))}
      ${c.lat !== null ? linha(c.ligado ? 'Visto por último' : 'Onde está', `<button class="txt" data-a="mapa" data-lat="${c.lat}" data-lon="${c.lon}">${esc(aqui || 'Ver no mapa')}</button>`) : ''}</dl>
    ${htmlAlcance()}
    ${uv || ur ? `<section class="sec com-acao"><h2>Últimas</h2><button class="txt" data-a="aba" data-t="diario">Ver diário</button></section>
    <div class="lista soltas">${[uv, ur].filter(Boolean).sort((a, b) => b.t1 - a.t1).map(i => `<p class="quando">${i.tipo === 'viagem' ? 'Viagem' : 'Recarga'}, ${dia(i.t1).toLowerCase()}</p>` + (i.tipo === 'viagem' ? htmlViagem(i, 'primeiro ultimo') : htmlRecarga(i, 'primeiro ultimo'))).join('')}</div>` : ''}`;
}
/* Com a bateria de agora, até onde dá para ir em cada tipo de caminho. */
function htmlAlcance() {
  const soc = est.carro.soc;
  if (soc === null) return '';
  const fs = D.consumoPorFaixa(viagens.filter(v => v.t1 >= Date.now() - 180 * 86400000)).filter(f => f.confiavel);
  if (!fs.length) return '';
  const max = Math.max(...fs.map(f => f.km / f.gasto));
  return `<section class="sec"><h2>Até onde vai com ${pct(soc)}</h2><p class="nota">Pelo consumo das suas viagens, até a bateria acabar.</p></section><div class="partes">${fs.map(f => {
    const k = f.km / f.gasto;
    return `<div class="parte"><div><b>${f.nome}</b><p class="n">${soc > 15 ? `${nf(k * (soc - 10))} km para chegar com 10%` : f.dica}</p></div><span class="c n">${nf(k * soc)} km</span><div class="medidor"><i style="width:${k / max * 100}%"></i></div></div>`;
  }).join('')}</div>`;
}
const htmlVivo = () => est.conta.pronta ? htmlPlaca() + htmlAdvertencia() + htmlAgora() : htmlAlerta() + htmlAgora();

/* ---------- agrupar ---------- */
function intervalo() {
  if (!marcando || !marcando.a) return null;
  const x = achar(marcando.a), y = marcando.b ? achar(marcando.b) : x;
  return { de: Math.min(x.t0, y.t0), ate: Math.max(x.t1, y.t1) };
}
const noIntervalo = it => { const r = intervalo(); return r && D.dentro(r, it); };
function htmlRodape() {
  const r = intervalo(), its = r ? itens.filter(i => D.dentro(r, i)) : [], vs = its.filter(i => i.tipo === 'viagem');
  const rs = its.length - vs.length;
  const pronto = its.length > 1 && vs.length;
  const t = !r ? 'Toque no primeiro e no último trecho da viagem.' : !marcando.b ? 'Agora toque no outro extremo da viagem.'
    : `${plural(vs.length, 'trecho', 'trechos')}${rs ? ' e ' + plural(rs, 'recarga', 'recargas') : ''}, ${km(D.soma(vs, v => v.km))}`;
  return `<div class="rodape"><p>${t}</p><div class="par"><button class="bt" data-a="cancelarmarcar">Cancelar</button><button class="bt forte" data-a="agrupar" ${pronto ? `data-de="${r.de}" data-ate="${r.ate}"` : 'disabled'}>Agrupar</button></div></div>`;
}
function folhaGrupo(de, ate, g) {
  const vs = viagens.filter(v => D.dentro({ de, ate }, v)).sort((a, b) => a.t0 - b.t0);
  let nome = g ? g.nome : '';
  if (!g && vs.length) {
    const p = vs[0].de; let longe = null, max = 0;
    vs.forEach(v => { if (v.ate.lat !== null && p.lat !== null) { const d = D.distanciaM(p, v.ate); if (d > max) { max = d; longe = v.ate; } } });
    const c = longe && (cidade(longe) || lugar(longe));
    nome = c ? 'Viagem a ' + c : 'Viagem de ' + curta(de);
  }
  abrirFolha(`<h2>${g ? 'Mudar o nome' : 'Agrupar viagem'}</h2>
    <label class="campo"><span>Nome da viagem</span><div class="entrada"><input id="g-nome" value="${esc(nome)}" maxlength="60" autocomplete="off"></div></label>
    <div class="fim"><button class="bt forte largo" data-a="salvargrupo" data-de="${de}" data-ate="${ate}" data-id="${g ? esc(g.id) : ''}">${g ? 'Salvar nome' : 'Agrupar'}</button><button class="txt" data-a="fechar">Cancelar</button></div>`);
}

/* ---------- detalhe da viagem ---------- */
const NOMES = { carro: 'Carro', diario: 'Diário', consumo: 'Consumo', custos: 'Custos', ajustes: 'Ajustes', viagem: 'Viagem' };
const deOnde = () => { const a = pilha[pilha.length - 1]; return (a && NOMES[a.tela]) || 'Carro'; };
const topo = (volta, acao = '') => `<div class="topo"><button class="volta" data-a="voltar">${I.volta}${volta}</button>${acao}</div>`;
const linha = (t, v, extra) => v === null || v === undefined || v === '' ? '' : `<div><dt>${t}</dt><dd class="n">${v}${extra ? `<small>${extra}</small>` : ''}</dd></div>`;

function telaViagem(id) {
  const v = achar(id);
  if (!v) return topo(deOnde()) + '<div class="vazio"><h2>Esta viagem não existe mais</h2></div>';
  if (v.tipo === 'grupo') return telaGrupo(v);
  const [a, b] = pontas(v), c = consumoTexto(v), mg = D.margem(v, cap());
  const ps = D.partes(v, cap());
  const local = (p, n, vazio) => `<button class="${n ? '' : 'sem'}" data-a="nomear" data-lat="${p.lat}" data-lon="${p.lon}" aria-label="Dar nome ao local: ${esc(n || vazio)}">${esc(n || vazio)}</button>`;
  const lim = mg ? [converte(mg.min), converte(mg.max)].filter(x => x !== null).sort((x, y) => x - y) : null;
  const max = ps.length ? Math.max(...ps.map(p => p.consumo)) : 0;
  return topo(deOnde()) + `<div class="rota"><span class="n">${hh(v.t0)}</span>${local(v.de, a, 'Dar nome à saída')}<span class="n">${hh(v.t1)}</span>${local(v.ate, b, 'Dar nome à chegada')}</div>
    <p class="data">${dia(v.t0, true)}</p>
    ${c.txt ? `<div class="destaque n"><b>${c.txt}</b><span>${unid()}</span></div>` : `<div class="destaque"><span>${maius(c.sem)}</span></div>`}
    ${c.aprox && lim && lim.length > 1 ? `<p class="nota">Fica entre ${nf(lim[0], 1)} e ${nf(lim[1], 1)}. A Geely informa a bateria sem casas decimais, e numa viagem curta 1% faz diferença.</p>` : v.gasto !== null && v.gasto < 2 ? `<p class="nota" style="padding:4px var(--margem) 0">A bateria caiu ${v.gasto <= 0 ? 'menos de 1%' : '1%'}. Agrupe com outras viagens para ter um número confiável.</p>` : ''}
    <div class="perfil" id="perfil"></div>
    ${htmlMapa(v)}
    <dl class="ficha">${linha('Distância', km(v.km))}${linha('Tempo', duracao(v.t1 - v.t0), v.media ? `média de ${nf(v.media)} km/h${v.vmax ? `, máxima de ${nf(v.vmax)}` : ''}` : '')}
      ${v.soc0 !== null ? linha('Bateria', `${pct(v.soc0)} → ${pct(v.soc1)}`, v.entrou ? `com ${nf(v.entrou)}% recarregados no caminho` : '') : ''}
      ${linha('Energia', v.kwh === null ? null : nf(v.kwh, 1) + ' kWh')}${linha(D.gastosDaViagem(gastos, v).length ? 'Custo da energia' : 'Custo', v.custo === null || v.custo === undefined ? null : reais(v.custo), v.custo ? `${reais(v.custo / v.km)} por km` : '')}${fichaGastos(v)}
      ${v.sobe || v.desce ? linha('Relevo', `subiu ${nf(v.sobe)} m`, `desceu ${nf(v.desce)} m`) : ''}
      ${v.bordo ? linha('Computador de bordo', nf(converte(v.bordo), 1) + ' ' + unid()) : ''}
      ${v.vao >= 10 ? linha('Maior trecho sem sinal', duracao(v.vao * D.MIN), v.gps ? 'percurso completado pelo GPS do celular' : '') : ''}</dl>
    ${ps.length ? `<section class="sec"><h2>Onde a bateria foi</h2><p class="nota">Consumo em ${unid()} por parte do caminho.</p></section><div class="partes">${ps.map(p => `<div class="parte"><div><b class="n">Do km ${nf(p.a)} ao ${nf(p.b)}</b><p class="n">${[p.sobe - p.desce > 30 ? `sobe ${nf(p.sobe - p.desce)} m` : p.desce - p.sobe > 30 ? `desce ${nf(p.desce - p.sobe)} m` : 'plano', p.media ? `${nf(p.media)} km/h` : '', p.semSinal ? 'com trecho sem sinal' : ''].filter(Boolean).join(', ')}</p></div><span class="c n">${nf(converte(p.consumo), 1)}</span><div class="medidor"><i style="width:${p.consumo / max * 100}%"></i></div></div>`).join('')}</div>` : ''}
    ${htmlGastosViagem(v)}
    <div class="pe-acoes">${v.ate.lat !== null ? `<button class="txt" data-a="mapa" data-lat="${v.ate.lat}" data-lon="${v.ate.lon}">Abrir a chegada no mapa</button>` : ''}
      <button class="txt" data-a="enviar" data-arq="${esc(v.arquivo)}">Enviar os dados desta viagem</button><button class="txt perigo" data-a="apagarviagem" data-id="${esc(v.id)}">Apagar viagem</button></div>`;
}
function telaGrupo(g) {
  const c = consumoTexto(g), ab = g.viagens.filter(v => v.gasto >= 2);
  return topo(deOnde(), `<button class="txt" data-a="renomear" data-id="${esc(g.id)}">Mudar nome</button>`) + `<div class="titulo" style="padding-top:6px"><h1>${esc(g.nome)}</h1><p class="n">${datas(g.t0, g.t1)}, das ${hh(g.t0)} às ${hh(g.t1)}</p></div>
    ${c.txt ? `<div class="destaque n"><b>${c.txt}</b><span>${unid()}</span></div>` : `<div class="destaque"><span>${maius(c.sem)}</span></div>`}
    <div class="perfil" id="perfil"></div>
    ${htmlMapa(g)}
    <dl class="ficha">${linha('Distância', km(g.km), plural(g.viagens.length, 'trecho', 'trechos'))}${linha('Tempo dirigindo', duracao(g.movimento), g.media ? `média de ${nf(g.media)} km/h` : '')}${linha('Energia usada', g.kwh === null ? null : nf(g.kwh, 1) + ' kWh')}
      ${linha('Custo da energia usada', g.custo === null ? null : reais(g.custo), g.custo ? `${reais(g.custo / g.km)} por km` : '')}${fichaGastos(g)}${g.recargas.length ? linha('Pago em recargas', g.pago === null ? 'falta informar' : reais(g.pago), plural(g.recargas.length, 'recarga', 'recargas')) : ''}
      ${g.sobe || g.desce ? linha('Relevo', `subiu ${nf(g.sobe)} m`, `desceu ${nf(g.desce)} m`) : ''}</dl>
    <section class="sec"><h2>Trechos e recargas</h2></section><div class="lista" style="margin-top:10px">${g.itens.slice().reverse().map((it, i, xs) => (i ? elo(it, xs[i - 1]) : '') + (it.tipo === 'viagem' ? htmlViagem(it, i === xs.length - 1 ? 'ultimo' : '') : htmlRecarga(it))).join('')}</div>
    ${htmlGastosViagem(g)}
    <div class="pe-acoes"><button class="txt perigo" data-a="desagrupar" data-id="${esc(g.id)}">Desagrupar</button><p class="nota">Os trechos e as recargas voltam separados para o diário. Nada é apagado.</p></div>`;
}

/* ---------- mapa: imagens do OpenStreetMap com o percurso por cima ---------- */
const comLugar = v => (v.gps || v.pontos).filter(p => p.lat !== null && p.lat !== undefined);
const temMapa = v => (v.tipo === 'grupo' ? v.viagens : [v]).some(x => comLugar(x).length > 1);
function htmlMapa(v) {
  if (!temMapa(v)) return '';
  const vs = v.tipo === 'grupo' ? v.viagens : [v];
  const aprox = vs.some(x => !x.gps);
  return `<section class="mapa-bloco"><div class="mapa" id="mapa"></div>
    ${aprox ? '<p class="nota">Sem o GPS do celular, o traço liga em linha reta os pontos que o carro enviou, um a cada 2 minutos ou mais.</p>' : ''}</section>`;
}
const mundo = p => { const s = Math.sin(p.lat * Math.PI / 180); return { x: (p.lon + 180) / 360, y: 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI) }; };

function criarMapa(el, v, cheio) {
  const linhas = (v.tipo === 'grupo' ? v.viagens : [v]).map(x => ({ v: x, gps: !!x.gps, ps: comLugar(x).map(p => Object.assign({ m: mundo(p), p }, {})) })).filter(l => l.ps.length > 1);
  const cargas = (v.tipo === 'grupo' ? v.recargas : []).filter(r => r.lat !== null).map(r => ({ m: mundo(r), r }));
  const todos = linhas.flatMap(l => l.ps).concat(cargas);
  el.innerHTML = `<div class="ladrilhos"></div><svg class="sobre" aria-hidden="true"></svg><p class="semmapa" hidden>Sem internet para carregar o mapa</p>
    ${cheio ? '<div class="zoom"><button data-z="1" aria-label="Aproximar">+</button><button data-z="-1" aria-label="Afastar">−</button></div>' : '<button class="ampliar" data-a="ampliar" aria-label="Abrir o mapa em tela cheia"></button>'}
    <button class="credito" data-a="credito">© OpenStreetMap</button>`;
  const camada = el.querySelector('.ladrilhos'), svg = el.querySelector('.sobre'), sem = el.querySelector('.semmapa');
  const W = el.clientWidth, H = el.clientHeight, fotos = new Map();
  let falhas = 0, vieram = 0, marca = null;
  const xs = todos.map(t => t.m.x), ys = todos.map(t => t.m.y), x0 = Math.min(...xs), x1 = Math.max(...xs), y0 = Math.min(...ys), y1 = Math.max(...ys);
  const folga = cheio ? 48 : 30;
  const Z0 = Math.min(16, Math.log2(Math.min((W - 2 * folga) / Math.max(x1 - x0, 1e-7), (H - 2 * folga) / Math.max(y1 - y0, 1e-7)) / 256));
  const vis = { x: (x0 + x1) / 2, y: (y0 + y1) / 2, z: Z0 };
  const tam = () => 256 * Math.pow(2, vis.z);
  const tela = m => [(m.x - vis.x) * tam() + W / 2, (m.y - vis.y) * tam() + H / 2];

  const compr = t => t.reduce((s, q, i) => s + (i ? Math.hypot(q.xy[0] - t[i - 1].xy[0], q.xy[1] - t[i - 1].xy[1]) : 0), 0);

  function pintarMapa() {
    const z = Math.max(1, Math.min(19, Math.ceil(vis.z - 0.3))), n = Math.pow(2, z), lado = tam() / n;
    const quer = new Set(), cx = vis.x * n, cy = vis.y * n, dx = W / 2 / lado, dy = H / 2 / lado;
    for (let i = Math.floor(cx - dx); i <= Math.floor(cx + dx); i++) for (let j = Math.max(0, Math.floor(cy - dy)); j <= Math.min(n - 1, Math.floor(cy + dy)); j++) {
      const k = `${z}/${((i % n) + n) % n}/${j}`;
      quer.add(k);
      if (!fotos.has(k)) {
        const f = new Image(), o = { f, z, i, j, ok: false };
        f.alt = ''; f.draggable = false; f.decoding = 'async';
        f.onload = () => { o.ok = true; vieram++; f.style.visibility = 'visible'; sem.hidden = true; limpar(quer); };
        f.onerror = () => { falhas++; fotos.delete(k); f.remove(); sem.hidden = vieram > 0; };
        f.style.visibility = 'hidden';
        f.src = `/mapa/${k}.png`;
        fotos.set(k, o); camada.appendChild(f);
      }
    }
    fotos.forEach(o => {
      const l = tam() / Math.pow(2, o.z), a = (o.i - vis.x * Math.pow(2, o.z)) * l + W / 2, b = (o.j - vis.y * Math.pow(2, o.z)) * l + H / 2;
      o.f.style.transform = `translate(${a}px,${b}px)`; o.f.style.width = o.f.style.height = Math.ceil(l * 100) / 100 + 0.5 + 'px'; o.f.style.zIndex = o.z === z ? 2 : 1;
    });
    limpar(quer);
    let g = '';
    for (const l of linhas) {
      const t = l.ps.map(p => ({ xy: tela(p.m), t: p.p.t }));
      const d = 'M' + t.map(q => q.xy.map(c => c.toFixed(1)).join(' ')).join('L');
      g += `<path class="m-borda" d="${d}"/>` + (l.gps ? `<path class="m-rota" d="${d}"/>` : t.slice(1).map((q, i) => `<path class="m-rota ${q.t - t[i].t > 10 * D.MIN ? 'm-vao' : ''}" d="M${t[i].xy.map(c => c.toFixed(1)).join(' ')}L${q.xy.map(c => c.toFixed(1)).join(' ')}"/>`).join('') + (compr(t) / t.length < 14 ? '' : t.map(q => `<circle class="m-ponto" cx="${q.xy[0].toFixed(1)}" cy="${q.xy[1].toFixed(1)}" r="3"/>`).join('')));
    }
    const pri = tela(linhas[0].ps[0].m), ul = linhas[linhas.length - 1].ps, ult = tela(ul[ul.length - 1].m);
    g += `<circle class="m-saida" cx="${pri[0]}" cy="${pri[1]}" r="7"/><circle class="m-chegada" cx="${ult[0]}" cy="${ult[1]}" r="8"/>`;
    g += cargas.map(c => { const [a, b] = tela(c.m); return `<g transform="translate(${a - 12} ${b - 12})"><rect class="m-carga" width="24" height="24" rx="5"/><path transform="translate(4 4) scale(.67)" fill="#fff" d="M13.5 2 5 13.5h5.5L9.5 22 19 9.8h-6z"/></g>`; }).join('');
    if (marca) { const [a, b] = tela(marca.m); g += `<circle class="m-marca" cx="${a}" cy="${b}" r="9"/>`; }
    svg.setAttribute('viewBox', `0 0 ${W} ${H}`); svg.innerHTML = g;
  }
  /* Tira as imagens de outro zoom só quando as novas já cobriram a tela. */
  function limpar(quer) {
    if ([...quer].some(k => !fotos.has(k) || !fotos.get(k).ok)) return;
    fotos.forEach((o, k) => { if (!quer.has(k)) { o.f.remove(); fotos.delete(k); } });
  }
  let agendado = 0;
  const pedir = () => { if (!agendado) agendado = requestAnimationFrame(() => { agendado = 0; pintarMapa(); }); };
  const aproximar = (dz, px = W / 2, py = H / 2) => {
    const a = { x: vis.x + (px - W / 2) / tam(), y: vis.y + (py - H / 2) / tam() };
    vis.z = Math.max(4, Math.min(18, vis.z + dz));
    vis.x = a.x - (px - W / 2) / tam(); vis.y = a.y - (py - H / 2) / tam();
    pedir();
  };
  if (cheio) {
    const dedos = new Map(); let antes = null, andou = 0, ultimoToque = 0;
    const media = () => { const q = [...dedos.values()]; return { x: q.reduce((s, p) => s + p.x, 0) / q.length, y: q.reduce((s, p) => s + p.y, 0) / q.length, d: q.length > 1 ? Math.hypot(q[0].x - q[1].x, q[0].y - q[1].y) : 0 }; };
    const pos = e => { const r = el.getBoundingClientRect(); return { x: e.clientX - r.left, y: e.clientY - r.top }; };
    el.addEventListener('pointerdown', e => { if (e.target.closest('button')) return; el.setPointerCapture(e.pointerId); dedos.set(e.pointerId, pos(e)); antes = media(); if (dedos.size === 1) andou = 0; });
    el.addEventListener('pointermove', e => {
      if (!dedos.has(e.pointerId)) return;
      dedos.set(e.pointerId, pos(e));
      const m = media(); andou += Math.hypot(m.x - antes.x, m.y - antes.y);
      vis.x -= (m.x - antes.x) / tam(); vis.y -= (m.y - antes.y) / tam();
      if (m.d && antes.d) aproximar(Math.log2(m.d / antes.d), m.x, m.y);
      antes = m; pedir();
    });
    const solta = e => {
      if (!dedos.delete(e.pointerId)) return;
      if (dedos.size) { antes = media(); andou = 99; return; }
      if (andou > 8 || e.type === 'pointercancel') return;
      const p = pos(e);
      if (e.timeStamp - ultimoToque < 300) aproximar(1, p.x, p.y); else mostrar(p);
      ultimoToque = e.timeStamp;
    };
    el.addEventListener('pointerup', solta); el.addEventListener('pointercancel', solta);
    el.querySelectorAll('.zoom button').forEach(b => b.addEventListener('click', () => aproximar(+b.dataset.z)));
  }
  /* Toque no percurso: diz como o carro estava naquele ponto. */
  function mostrar(p) {
    let melhor = null, dist = 34;
    for (const l of linhas) for (const q of l.ps) { const [a, b] = tela(q.m), d = Math.hypot(a - p.x, b - p.y); if (d < dist) { dist = d; melhor = { q, v: l.v }; } }
    marca = melhor && melhor.q; pedir();
    const t = $('#leitura-mapa');
    if (!melhor) { t.className = 'leitura vazia'; t.textContent = 'Toque no percurso para ver bateria, altitude e hora.'; return; }
    const { q: { p: x }, v: vv } = melhor, soc = D.interpolar(vv.pontos, 'km', x.km, 'soc');
    t.className = 'leitura n';
    t.innerHTML = `<span>km ${nf(x.km, vv.km < 30 ? 1 : 0)}</span><span>${hh(x.t)}</span>${soc === null ? '' : `<span>${pct(soc)}</span>`}${x.alt === null || x.alt === undefined ? '' : `<span>${nf(x.alt)} m</span>`}${x.v === null || x.v === undefined ? '' : `<span>${nf(x.v)} km/h</span>`}`;
  }
  pintarMapa();
}
function telaMapa() {
  return topo('Viagem') + '<div class="mapa cheio" id="mapa"></div><div class="pe-mapa"><p class="leitura vazia" id="leitura-mapa">Toque no percurso para ver bateria, altitude e hora.</p></div>';
}

/* ---------- perfil da estrada: bateria em cima, relevo embaixo, mesmo eixo de km ---------- */
function dadosPerfil(v) {
  if (v.tipo !== 'grupo') return { km: v.km, bat: [v.pontos.filter(p => p.soc !== null)], rel: (v.gps || v.pontos).filter(p => p.alt !== null && p.alt !== undefined), rec: [], div: [] };
  const o = { km: v.km, bat: [], rel: [], rec: [], div: [] };
  let base = 0;
  for (const it of v.itens) {
    if (it.tipo === 'recarga') { o.rec.push({ km: base, s0: it.soc0, s1: it.soc1 }); continue; }
    const mv = p => Object.assign({}, p, { km: p.km + base });
    o.bat.push(it.pontos.filter(p => p.soc !== null).map(mv));
    o.rel.push(...(it.gps || it.pontos).filter(p => p.alt !== null && p.alt !== undefined).map(mv));
    base += it.km; o.div.push(base);
  }
  return o;
}
function desenharPerfil() {
  const el = $('#perfil');
  if (!el) return;
  const v = achar(rota.id), d = dadosPerfil(v);
  if (!d.bat.some(b => b.length > 1)) { el.remove(); return; }
  const W = el.clientWidth || 390, m = 20, larg = W - 2 * m, bA = 26, bH = 96, rA = bA + bH + 30, rH = d.rel.length > 2 ? 62 : 0, H = rA + rH + 24;
  const todosB = d.bat.flat(), socs = todosB.map(p => p.soc).concat(d.rec.flatMap(r => [r.s0, r.s1]));
  let s0 = Math.min(...socs), s1 = Math.max(...socs);
  if (s1 - s0 < 10) { const c = (s0 + s1) / 2; s0 = c - 5; s1 = c + 5; }
  const X = k => m + k / d.km * larg, Y = s => bA + (s1 - s) / (s1 - s0) * bH;
  let g = '';
  for (const b of d.bat) for (let i = 1; i < b.length; i++) {
    const a = b[i - 1], c = b[i];
    g += `<path class="p-bat ${c.t - a.t > 10 * D.MIN ? 'p-vao' : ''}" d="M${X(a.km).toFixed(1)} ${Y(a.soc).toFixed(1)}L${X(c.km).toFixed(1)} ${Y(c.soc).toFixed(1)}"/>`;
  }
  g += d.rec.map(r => `<line class="p-rec" x1="${X(r.km)}" x2="${X(r.km)}" y1="${Y(r.s0)}" y2="${Y(r.s1)}"/>`).join('');
  let rel = '';
  if (rH) {
    const hs = d.rel.map(p => p.alt), h0 = Math.min(...hs); let h1 = Math.max(...hs);
    const topoAlt = d.rel.find(p => p.alt === h1), real = h1;
    if (h1 - h0 < 60) h1 = h0 + 60;
    const Z = h => rA + 8 + (h1 - h) / (h1 - h0) * (rH - 12);
    const p0 = d.rel[0], pn = d.rel[d.rel.length - 1];
    rel = `<path class="p-rel" d="M${X(p0.km)} ${rA + rH}L${d.rel.map(p => X(p.km).toFixed(1) + ' ' + Z(p.alt).toFixed(1)).join('L')}L${X(pn.km)} ${rA + rH}Z"/>`;
    const xt = Math.max(m + 24, Math.min(W - m - 24, X(topoAlt.km)));
    if (real - h0 >= 30) rel += `<text x="${xt}" y="${Z(real) - 5}" text-anchor="middle">${nf(real)} m</text>`;
  }
  const passo = [1, 2, 5, 10, 20, 25, 50, 100, 200, 250, 500].find(x => d.km / x <= 5) || 1000;
  let eixo = `<line class="p-eixo" x1="${m}" x2="${W - m}" y1="${rA + rH}" y2="${rA + rH}"/>`;
  for (let k = 0; k <= d.km; k += passo) if (k === 0 || X(k) < W - m - 14) eixo += `<text x="${X(k)}" y="${rA + rH + 17}" text-anchor="${k ? 'middle' : 'start'}">${k ? nf(k) : 'km 0'}</text>`;
  const pri = todosB[0], ult = todosB[todosB.length - 1];
  // Rótulos das pontas: acima da linha se couber sem cruzar, senão abaixo.
  const rot = (p, fim) => {
    const x0 = fim ? W - m - 40 : m, x1 = fim ? W - m : m + 40;
    const ys = todosB.concat(d.rec.flatMap(r => [{ km: r.km, soc: r.s0 }, { km: r.km, soc: r.s1 }])).filter(q => X(q.km) >= x0 - 12 && X(q.km) <= x1 + 12).map(q => Y(q.soc)).concat([Y(p.soc)]);
    const sobe = Math.min(...ys) - 9, desce = Math.max(...ys) + 20;
    const y = sobe > 12 && Math.abs(sobe - Y(p.soc)) <= Math.abs(desce - Y(p.soc)) ? sobe : desce;
    return `<text class="f" x="${fim ? W - m : m}" y="${y}" ${fim ? 'text-anchor="end"' : ''}>${pct(p.soc)}</text>`;
  };
  const divs = d.div.slice(0, -1).map(k => `<line class="p-ini" x1="${X(k)}" x2="${X(k)}" y1="${bA}" y2="${rA + rH}"/>`).join('');
  el.innerHTML = `<p class="leitura vazia n" id="leitura">Deslize o dedo no gráfico para ver cada ponto.</p>
    <svg viewBox="0 0 ${W} ${H}" height="${H}" role="img" aria-label="Bateria de ${pct(pri.soc)} a ${pct(ult.soc)} em ${km(d.km)}">${rel}${eixo}${divs}${g}
    ${rot(pri, false)}${rot(ult, true)}
    <g id="cursor" visibility="hidden"><line class="p-cur" y1="${bA - 6}" y2="${rA + rH}"/><circle class="p-bola" r="7"/></g></svg>`;
  const svg = el.querySelector('svg'), cur = $('#cursor'), txt = $('#leitura');
  const vel = v.tipo === 'grupo' ? [] : (v.gps || v.pontos).filter(p => p.v !== null && p.v !== undefined);
  const mover = e => {
    const k = Math.max(0, Math.min(d.km, (e.clientX - svg.getBoundingClientRect().left - m) / larg * d.km));
    const soc = D.interpolar(todosB, 'km', k, 'soc'), t = D.interpolar(d.rel.length > 2 ? d.rel : todosB, 'km', k, 't'), alt = d.rel.length > 2 ? D.interpolar(d.rel, 'km', k, 'alt') : null;
    const ve = vel.length > 4 ? D.interpolar(vel, 'km', k, 'v') : null;
    cur.setAttribute('visibility', 'visible'); cur.setAttribute('transform', `translate(${X(k)} 0)`); cur.querySelector('circle').setAttribute('cy', Y(soc));
    txt.className = 'leitura n';
    txt.innerHTML = `<span>km ${nf(k, d.km < 30 ? 1 : 0)}</span><span>${hh(t)}</span><span>${pct(soc)}</span>${alt !== null ? `<span>${nf(alt)} m</span>` : ''}${ve !== null ? `<span>${nf(ve)} km/h</span>` : ''}`;
  };
  svg.addEventListener('pointerdown', mover);
  svg.addEventListener('pointermove', e => { if (e.buttons || e.pointerType === 'touch') mover(e); });
}

/* ---------- recarga ---------- */
const paraCampo = t => { const d = new Date(t - new Date(t).getTimezoneOffset() * 60000); return d.toISOString().slice(0, 16); };
let editando = null;
function folhaRecarga(r) {
  editando = r;
  const nova = !r.id, c0 = r.soc0, c1 = r.soc1;
  abrirFolha(`<h2>${nova ? 'Nova recarga' : 'Recarga' + (nomeRecarga(r) ? ' em ' + esc(nomeRecarga(r)) : '')}</h2>
    ${nova ? '' : `<p class="nota n">${dia(r.t0, true)}, das ${hh(r.t0)} às ${hh(r.t1)}. De ${nf(c0)} para ${pct(c1)}${r.kwh ? `, cerca de ${nf(r.kwh, 1)} kWh` : ''}.</p>`}
    <label class="campo"><span>Quanto custou?</span><div class="entrada grande"><i>R$</i><input id="r-valor" inputmode="decimal" autocomplete="off" placeholder="0,00" value="${r.valor === null ? '' : nf(r.valor, 2)}"></div></label>
    <div class="rapidos"><button data-a="r-tarifa" id="r-tarifa"></button><button data-a="r-gratis">Foi de graça</button></div>
    <details class="mais" ${nova ? 'open' : ''}><summary>${nova ? 'Dados da recarga' : 'Corrigir bateria, energia, local ou horário'}</summary>
    <div class="dois"><label class="campo"><span>Bateria antes</span><div class="entrada"><input id="r-s0" inputmode="numeric" value="${c0 === null ? '' : nf(c0)}"><i>%</i></div></label>
      <label class="campo"><span>Bateria depois</span><div class="entrada"><input id="r-s1" inputmode="numeric" value="${c1 === null ? '' : nf(c1)}"><i>%</i></div></label></div>
    <label class="campo"><span>Energia mostrada no carregador</span><div class="entrada"><input id="r-kwh" inputmode="decimal" placeholder="opcional" value="${r.kwhMedido === null ? '' : nf(r.kwhMedido, 1)}"><i>kWh</i></div><small id="r-est"></small></label>
    <label class="campo"><span>Onde</span><div class="entrada"><input id="r-lugar" autocomplete="off" maxlength="60" placeholder="${esc(lugar(r) || 'Casa, posto, shopping')}" value="${esc(r.lugar || '')}"></div></label>
    <label class="campo"><span>Começou</span><div class="entrada"><input id="r-t0" type="datetime-local" value="${paraCampo(r.t0)}"></div></label>
    <label class="campo"><span>Terminou</span><div class="entrada"><input id="r-t1" type="datetime-local" value="${paraCampo(r.t1)}"></div></label></details>
    <p class="erro" id="r-erro" hidden></p>
    <div class="fim"><button class="bt azul largo" data-a="salvarrecarga">Salvar recarga</button>${nova ? '<button class="txt" data-a="fechar">Cancelar</button>' : '<button class="txt perigo" data-a="apagarrecarga">Apagar recarga</button>'}</div>`);
  const conta = () => {
    const a = lerNum($('#r-s0').value), b = lerNum($('#r-s1').value), k = lerNum($('#r-kwh').value);
    const e = a !== null && b > a ? (b - a) / 100 * cap() : null;
    $('#r-est').textContent = e ? `Pela bateria, entraram cerca de ${nf(e, 1)} kWh.` : '';
    const bt = $('#r-tarifa');
    bt.textContent = !prefs.tarifa ? 'Usar tarifa de casa' : (k || e) ? `Em casa: ${reais((k || e) * prefs.tarifa)}` : 'Usar tarifa de casa';
    bt.dataset.v = prefs.tarifa && (k || e) ? ((k || e) * prefs.tarifa).toFixed(2) : '';
  };
  ['#r-s0', '#r-s1', '#r-kwh'].forEach(s => $(s).addEventListener('input', conta));
  conta();
}
function salvarRecarga() {
  const erro = t => { const e = $('#r-erro'); $('.mais').open = true; e.textContent = t; e.hidden = false; e.scrollIntoView({ block: 'center' }); };
  const v = lerNum($('#r-valor').value), a = lerNum($('#r-s0').value), b = lerNum($('#r-s1').value), k = lerNum($('#r-kwh').value);
  const t0 = new Date($('#r-t0').value).getTime(), t1 = new Date($('#r-t1').value).getTime();
  if (Number.isNaN(v) || v < 0) return erro('O valor precisa ser um número, como 38,50.');
  if (a === null || b === null || !(a >= 0 && b <= 100)) return erro('Informe a bateria antes e depois, de 0 a 100%.');
  if (b <= a) return erro('A bateria depois precisa ser maior que antes.');
  if (Number.isNaN(k) || k < 0) return erro('A energia precisa ser um número, como 17,5.');
  if (!t0 || !t1 || t1 < t0) return erro('O fim da recarga precisa ser depois do começo.');
  const r = editando;
  N.salvarRecarga(JSON.stringify({ id: r.id || '', inicio: t0, fim: t1, soc0: a, soc1: b, valor: v, kwh: k || null, lugar: $('#r-lugar').value.trim() || null, lat: r.lat, lon: r.lon, odo: r.odo, auto: r.auto }));
  recalcular(); fecharFolha(); pintar(); avisar('Recarga salva');
}

/* ---------- consumo ---------- */
function telaConsumo() {
  const desde = periodo ? Date.now() - periodo * 86400000 : 0;
  const vs = viagens.filter(v => v.t1 >= desde), sabe = vs.filter(v => v.gasto !== null);
  const kms = D.soma(sabe, v => v.km), c = resumoTexto(sabe);
  const pb = (d, t) => `<button data-a="periodo" data-d="${d}" aria-pressed="${periodo === d}">${t}</button>`;
  let h = `<div class="titulo"><h1>Consumo</h1></div><div class="periodo">${pb(30, '30 dias')}${pb(90, '3 meses')}${pb(0, 'Tudo')}</div>`;
  if (!c) return h + `<div class="vazio"><h2>Ainda não há viagens medidas neste período</h2><p>Os números aparecem depois das primeiras viagens com queda de pelo menos 2% da bateria.</p></div>`;
  h += `<div class="destaque n"><b>${c}</b><span>${unid()}</span></div><p class="nota">Média de ${km(kms)} em ${plural(sabe.length, 'viagem', 'viagens')}.</p>`;
  const f = D.consumoPorFaixa(vs);
  h += `<section class="sec"><h2>Por tipo de caminho</h2><p class="nota">Quanto o carro gasta e até onde vai com 100% de bateria.</p></section><div class="partes">${f.map(x => {
    const falta = Math.max(1, Math.ceil(20 - x.km));
    return `<div class="faixa"><b>${x.nome}</b><span class="c n">${x.confiavel ? nf(consumo(x.gasto / 100 * cap(), x.km), 1) : ''}</span><p>${x.dica}</p><p class="n">${x.confiavel ? `vai até ${nf(x.km / x.gasto * 100)} km` : x.km < 20 ? `faltam ${falta} km para medir` : 'falta gastar mais bateria para medir'}</p></div>`;
  }).join('')}</div>`;
  h += htmlDispersao(sabe.filter(v => v.media && v.gasto >= 2));
  return h;
}
function htmlDispersao(vs) {
  if (vs.length < 4) return '';
  const W = 352, H = 210, e = 30, b = 26, xs = vs.map(v => v.media), ys = vs.map(v => consumo(v.kwh, v.km));
  const xm = Math.max(80, Math.ceil(Math.max(...xs) / 20) * 20), ym = Math.ceil(Math.max(...ys) * 1.1 / 5) * 5;
  const X = x => e + x / xm * (W - e - 8), Y = y => 8 + (ym - y) / ym * (H - b - 8), kmax = Math.max(...vs.map(v => v.km));
  const py = ym > 20 ? 10 : 5;
  let g = '';
  for (let y = 0; y <= ym; y += py) g += `<line x1="${e}" x2="${W}" y1="${Y(y)}" y2="${Y(y)}"/><text x="${e - 6}" y="${Y(y) + 4}" text-anchor="end">${y}</text>`;
  for (let x = 20; x <= xm; x += 20) if (x !== xm - 20 || xm < 100) g += `<text x="${X(x)}" y="${H - 6}" text-anchor="${x === xm ? 'end' : 'middle'}">${x}${x === xm ? ' km/h' : ''}</text>`;
  g += vs.map((v, i) => `<circle cx="${X(v.media).toFixed(1)}" cy="${Y(ys[i]).toFixed(1)}" r="${(4 + 10 * Math.sqrt(v.km / kmax)).toFixed(1)}" />`).join('') + vs.map((v, i) => `<circle class="alvo" cx="${X(v.media).toFixed(1)}" cy="${Y(ys[i]).toFixed(1)}" r="16" data-a="item" data-id="${esc(v.id)}"/>`).join('');
  return `<section class="sec"><h2>Velocidade e consumo</h2><p class="nota">Cada círculo é uma viagem, maior quanto mais longa. Mais alto ${prefs.unidade === 'kwh' ? 'gasta mais' : 'rende mais'}. Toque para abrir.</p></section><div class="disp"><svg viewBox="0 0 ${W} ${H}" role="img" aria-label="Consumo de cada viagem pela velocidade média">${g}</svg></div>`;
}

/* ---------- custos ---------- */
const TIPOS = [
  ['pedagio', 'Pedágio', '<path d="M5 20V7M3 20h4M5 10l15-4M10 8.7l1 3M15 7.4l1 3"/>'],
  ['estacionamento', 'Estacionamento', '<path d="M16 5H8v14h8M8 12h6"/>'],
  ['seguro', 'Seguro', '<path d="M12 3l7.5 2.8V12c0 4.5-3.2 7.6-7.5 9-4.3-1.4-7.5-4.5-7.5-9V5.8z"/>'],
  ['imposto', 'IPVA e licenciamento', '<path d="M6 3h8l4 4v14H6zM9 12h6M9 16h6"/>'],
  ['manutencao', 'Manutenção', '<path d="M20 7.5a4.5 4.5 0 0 1-6 4.2L7.5 18.2a1.9 1.9 0 0 1-2.7-2.7L11.3 9A4.5 4.5 0 0 1 16.5 3l-2.7 2.7.5 2.5 2.5.5z"/>'],
  ['financiamento', 'Financiamento', '<path d="M4 6h16v14H4zM4 10.5h16M8 3.5V7M16 3.5V7"/>'],
  ['outro', 'Outro', '<path d="M5 12h.01M12 12h.01M19 12h.01"/>'],
];
const tipoDe = k => TIPOS.find(t => t[0] === k) || TIPOS[TIPOS.length - 1];
const nomeGasto = g => g.detalhe || tipoDe(g.categoria)[1];
const porKm = v => reais(v) + ' por km';

function lancamento(x) {
  if (x.tipo === 'recarga') {
    const k = x.kwhMedido || x.kwh;
    return `<button class="lanc" data-a="item" data-id="${esc(x.id)}"><span class="serv">${I.raio}</span><span class="q"><b>${esc(nomeRecarga(x) || 'Recarga')}</b><span class="n">${curta(x.t1)}${k ? `, ${nf(k, 1)} kWh` : ''}</span></span>${x.valor === null ? '<span class="pede">Informar valor</span>' : `<span class="valor n">${x.valor === 0 ? 'Grátis' : reais(x.valor)}</span>`}</button>`;
  }
  const g = x.gasto, t = tipoDe(g.categoria);
  return `<button class="lanc" data-a="gasto" data-id="${esc(g.id)}"><span class="serv neutro">${ic(t[2])}</span><span class="q"><b>${esc(nomeGasto(g))}</b><span class="n">${curta(x.t)}${g.detalhe ? ', ' + t[1].toLowerCase().replace('ipva', 'IPVA') : ''}${x.de > 1 ? `, parcela ${x.n} de ${x.de}` : ''}</span></span><span class="valor n">${reais(x.valor)}</span></button>`;
}
function htmlEconomia() {
  const desde = Date.now() - 30 * 86400000, e = D.economia(viagens, desde, prefs.litro, prefs.kml);
  const fora = e.deFora > 1 ? ` Ficaram de fora ${km(e.deFora)} sem leitura da bateria.` : '';
  if (!e.km) return `<div class="bloco"><p class="nota">${viagens.some(v => v.t1 >= desde) ? 'Registre o valor de uma recarga ou informe a tarifa de casa para ver quanto custa cada quilômetro.' : 'Sem viagens medidas nos últimos 30 dias.'}</p>${prefs.tarifa ? '' : '<button class="txt" data-a="ajuste" data-c="tarifa">Informar tarifa de casa</button>'}</div>`;
  if (e.gasolina === null) return `<div class="destaque n"><b>${reais(e.eletrico / e.km)}</b><span>por km</span></div><p class="nota">Nos últimos 30 dias, ${reais(e.eletrico)} em energia para rodar ${km(e.km)}.${fora}</p>
    <div class="bloco"><button class="bt forte largo" data-a="gasolina">Comparar com a gasolina</button></div>`;
  const max = Math.max(e.eletrico, e.gasolina), barra = (n, p, v, cls) => `<div class="parte larga"><div><b>${n}</b><p class="n">${p}</p></div><span class="c n">${reais(v)}</span><div class="medidor"><i class="${cls}" style="width:${v / max * 100}%"></i></div></div>`;
  return `<div class="destaque n"><b>${reais(Math.abs(e.poupou))}</b><span>${e.poupou >= 0 ? 'a menos que a gasolina' : 'a mais que a gasolina'}</span></div><p class="nota">Nos últimos 30 dias, em ${km(e.km)}.${fora}</p>
    <div class="partes">${barra('Seu carro', `${porKm(e.eletrico / e.km)}, energia usada`, e.eletrico, '')}${barra('Carro a gasolina', `${porKm(e.gasolina / e.km)}, fazendo ${nf(prefs.kml, prefs.kml % 1 ? 1 : 0)} km por litro`, e.gasolina, 'cinza')}</div>
    <div class="bloco" style="margin-top:4px"><button class="txt" data-a="gasolina">Gasolina a ${reais(prefs.litro)} o litro. Mudar</button></div>`;
}
function htmlCiclo(c, i) {
  const k = 'c' + c.ini, ab = abertos.has(k) !== (i === 0), fatura = !!prefs.fatura, d0 = new Date(c.ini);
  const nome = fatura ? datas(c.ini, c.fim - D.HORA, 'short') : maius(d0.toLocaleDateString('pt-BR', { month: 'long' })) + (d0.getFullYear() !== new Date().getFullYear() ? ' de ' + d0.getFullYear() : '');
  const soma = c.energia + (total ? c.outros : 0), xs = [...c.recargas, ...(total ? c.gastos : [])].sort((a, b) => (b.t1 || b.t) - (a.t1 || a.t));
  const faltam = Math.max(1, Math.ceil((c.fim - Date.now()) / 86400000)), n = c.semValor.length;
  const sub = [c.km ? km(c.km) : '', c.kwh ? nf(c.kwh, 1) + ' kWh' : ''].filter(Boolean).join(' e ');
  return `<div class="ciclo"><div class="mes"><div><h2>${nome}</h2><p class="n">${c.atual && fatura ? `Fecha em ${plural(faltam, 'dia', 'dias')}${sub ? '<br>' : ''}` : ''}${sub}</p></div><div class="med n">${!soma && n ? '' : `<b>${reais(soma)}</b>`}${!n && c.km >= 20 && soma ? `<p>${porKm(soma / c.km)}</p>` : ''}</div></div>
    ${total && c.energia && c.outros ? `<div class="medidor dupla"><i class="azul" style="width:${c.energia / soma * 100}%"></i></div><p class="legenda n"><span>Energia ${reais(c.energia)}</span><span>Outros ${reais(c.outros)}</span></p>` : ''}
    ${n ? `<p class="nota">Falta o valor de ${n === 1 ? 'uma recarga' : n + ' recargas'}.</p>` : ''}
    ${!total && c.outros ? `<p class="nota n">Fora deste total: ${reais(c.outros)} em outros gastos.</p>` : ''}
    ${xs.length ? `<button class="abre" data-a="abrir" data-id="${k}" aria-expanded="${ab}">${plural(xs.length, 'lançamento', 'lançamentos')}${I.baixo}</button>${ab ? `<div class="lancs">${xs.map(lancamento).join('')}</div>` : ''}` : ''}</div>`;
}
function telaCustos() {
  const cs = D.ciclos(viagens, recargas, gastos, prefs.fatura || 1, Date.now()).filter(c => c.recargas.length || c.gastos.length || c.atual);
  const seg = (v, t) => `<button data-a="total" data-v="${v}" aria-pressed="${total === !!v}">${t}</button>`;
  return `<div class="titulo"><h1>Custos</h1></div>${htmlEconomia()}
    <section class="sec com-acao"><h2>Gastos</h2><button class="txt" data-a="fatura">${prefs.fatura ? `Fatura fecha dia ${prefs.fatura}` : 'Por mês'}</button></section>
    <div class="periodo" style="padding-top:8px">${seg(0, 'Energia')}${seg(1, 'Custo total')}</div>
    ${cs.length ? cs.map(htmlCiclo).join('') : `<div class="bloco"><p class="nota">As recargas aparecem aqui assim que forem registradas.</p></div>`}
    <div class="bloco" style="margin-top:22px">${total ? '<button class="bt largo" data-a="novogasto">Adicionar gasto</button>' : '<button class="bt largo" data-a="novarecarga">Nova recarga</button>'}</div>
    ${total ? '<p class="nota" style="padding:10px var(--margem) 0">Pedágio, estacionamento, seguro, IPVA, manutenção e o que mais o carro custar.</p>' : ''}`;
}
const fichaGastos = v => { const x = D.soma(D.gastosDaViagem(gastos, v), g => g.valor); return x ? linha('Pedágio e outros', reais(x)) + (v.custo ? linha('Custo total', reais(v.custo + x), porKm((v.custo + x) / v.km)) : '') : ''; };
function htmlGastosViagem(v) {
  const gs = D.gastosDaViagem(gastos, v);
  return `<section class="sec"><h2>Outros gastos</h2>${gs.length ? '' : '<p class="nota">Pedágio e estacionamento entram no custo da viagem.</p>'}</section>
    ${gs.length ? `<div class="lancs avulsas">${gs.map(g => lancamento({ tipo: 'gasto', gasto: g, valor: g.valor, t: g.t, n: 1, de: 1 })).join('')}</div>` : ''}<div class="bloco" style="margin-top:4px"><button class="txt" data-a="novogasto" data-id="${esc(v.id)}">Adicionar gasto</button></div>`;
}
let gastoAberto = null;
const soDia = t => paraCampo(t).slice(0, 10);
function folhaGasto(g) {
  gastoAberto = g;
  abrirFolha(`<h2>${g.id ? 'Gasto' : 'Novo gasto'}</h2>${g.naViagem ? `<p class="nota">Na viagem de ${datas(g.t, g.t)}.</p>` : ''}
    <div class="rapidos" role="group" aria-label="Tipo de gasto">${TIPOS.map(t => `<button data-a="tipogasto" data-v="${t[0]}" aria-pressed="${t[0] === g.categoria}">${t[1]}</button>`).join('')}</div>
    <label class="campo"><span>Quanto custou?</span><div class="entrada grande"><i>R$</i><input id="x-valor" inputmode="decimal" autocomplete="off" placeholder="0,00" value="${g.valor === null ? '' : nf(g.valor, 2)}"></div></label>
    <label class="campo"><span>Detalhe</span><div class="entrada"><input id="x-det" autocomplete="off" maxlength="60" placeholder="opcional" value="${esc(g.detalhe || '')}"></div></label>
    ${g.naViagem ? '' : `<div class="dois"><label class="campo"><span>Data</span><div class="entrada"><input id="x-dia" type="date" value="${soDia(g.t)}"></div></label>
      <label class="campo"><span>Meses</span><div class="entrada"><input id="x-meses" inputmode="numeric" autocomplete="off" value="${g.meses || 1}"></div></label></div><p class="nota" style="margin-top:6px">Para parcelas, digite por quantos meses este valor se repete.</p>`}
    <p class="erro" id="x-erro" hidden></p>
    <div class="fim"><button class="bt forte largo" data-a="salvargasto">Salvar gasto</button>${g.id ? '<button class="txt perigo" data-a="apagargasto">Apagar gasto</button>' : '<button class="txt" data-a="fechar">Cancelar</button>'}</div>`);
}
function guardarGastos() {
  grava('gastos', gastos);
  const l = gastos.slice().sort((a, b) => a.t - b.t).map(g => [soDia(g.t), tipoDe(g.categoria)[1], (g.detalhe || '').replace(/[,\n"]/g, ' '), g.valor.toFixed(2), g.meses || 1, g.naViagem ? 'sim' : ''].join(','));
  N.planilhaGastos(l.length ? 'data,tipo,detalhe,valor_reais,meses,na_viagem\n' + l.join('\n') + '\n' : '');
}
function salvarGasto() {
  const erro = t => { const e = $('#x-erro'); e.textContent = t; e.hidden = false; e.scrollIntoView({ block: 'center' }); };
  const g = gastoAberto, v = lerNum($('#x-valor').value);
  if (!(v > 0)) return erro('Digite quanto custou, como 12,80.');
  let t = g.t, meses = 1;
  if (!g.naViagem) {
    const [a, m, d] = $('#x-dia').value.split('-').map(Number); meses = lerNum($('#x-meses').value) || 1;
    if (!a) return erro('Escolha a data.');
    if (!Number.isInteger(meses) || meses < 1 || meses > 120) return erro('Meses precisa ser um número de 1 a 120.');
    t = new Date(a, m - 1, d, 12).getTime();
  }
  const novo = { id: g.id || 'x' + Date.now(), categoria: g.categoria, detalhe: $('#x-det').value.trim() || null, valor: v, t, meses, naViagem: !!g.naViagem };
  gastos = gastos.filter(x => x.id !== novo.id).concat([novo]);
  guardarGastos(); fecharFolha(); pintar(); avisar('Gasto salvo');
}
function folhaGasolina() {
  abrirFolha(`<h2>Comparar com a gasolina</h2><p class="nota">Pense no carro que você usaria no lugar deste.</p>
    <label class="campo"><span>Preço da gasolina</span><div class="entrada grande"><i>R$</i><input id="g-litro" inputmode="decimal" autocomplete="off" placeholder="0,00" value="${prefs.litro ? nf(prefs.litro, 2) : ''}"></div></label>
    <label class="campo"><span>Quantos km ele faz por litro?</span><div class="entrada"><input id="g-kml" inputmode="decimal" autocomplete="off" placeholder="12" value="${prefs.kml ? String(prefs.kml).replace('.', ',') : ''}"><i>km/L</i></div></label>
    <p class="erro" id="g-erro" hidden></p><div class="fim"><button class="bt forte largo" data-a="salvargasolina">Salvar</button><button class="txt" data-a="fechar">Cancelar</button></div>`);
}
function folhaFatura() {
  abrirFolha(`<h2>Como separar os gastos</h2><p class="nota">Se você paga no cartão, os gastos podem seguir a fatura. Sem dia de fechamento, vale o mês do calendário.</p>
    <label class="campo"><span>Dia em que a fatura fecha</span><div class="entrada"><input id="f-dia" inputmode="numeric" autocomplete="off" maxlength="2" placeholder="nenhum" value="${prefs.fatura || ''}"></div></label>
    <p class="erro" id="f-erro" hidden></p><div class="fim"><button class="bt forte largo" data-a="salvarfatura">Salvar</button><button class="txt" data-a="${prefs.fatura ? 'semfatura' : 'fechar'}">${prefs.fatura ? 'Voltar para o mês do calendário' : 'Cancelar'}</button></div>`);
}

/* ---------- ajustes ---------- */
const aj = (a, t, p, v, extra = '') => `<button class="ajuste" data-a="${a}" ${extra}><span><b>${t}</b>${p ? `<p>${p}</p>` : ''}</span>${v === undefined ? '' : `<span class="v n">${v}</span>`}</button>`;
function telaAjustes() {
  const m = est.monitor.ligado, p = est.permissoes;
  return `<div class="titulo"><h1>Ajustes</h1></div><div class="ajustes">
    ${aj('conta', 'Conta Geely', est.conta.pronta ? `Carro com chassi final ${esc(est.conta.final)}` : 'Necessária para o registro automático', est.conta.pronta ? 'Conectada' : 'Conectar')}
    <button class="ajuste" data-a="monitor" role="switch" aria-checked="${m}"><span><b>Registro automático</b><p>Anota viagens e recargas sozinho</p></span><span class="sw"></span></button>
    ${aj('segundoplano', 'Funcionar em segundo plano', p.bateria && p.alarmes ? 'Liberado no Android' : 'O Android pode pausar o registro', p.bateria && p.alarmes ? undefined : 'Liberar')}
    ${aj('notificacoes', 'Notificações', 'Escolher quais aparecem')}
    ${aj('ajuste', 'Capacidade da bateria', 'Usada para converter % em kWh', nf(cap(), 1) + ' kWh', 'data-c="capacidade"')}
    ${aj('ajuste', 'Tarifa de casa', 'Para calcular recargas em casa', prefs.tarifa ? reais(prefs.tarifa) + '/kWh' : 'Informar', 'data-c="tarifa"')}
    ${aj('unidade', 'Unidade de consumo', '', unid())}
    ${aj('ir', 'Lugares com nome', lugares.length ? lugares.map(l => esc(l.nome)).join(', ') : 'Toque num local dentro de uma viagem para dar nome', undefined, 'data-t="lugares"')}
    ${aj('ir', 'Arquivos', 'Enviar ou apagar os dados gravados', undefined, 'data-t="arquivos"')}</div>
    <p class="nota" style="padding:18px var(--margem) 0">Consumo EV ${esc(est.app)}. A leitura pela nuvem não é um recurso oficial da Geely.</p>`;
}
function telaLugares() {
  return topo('Ajustes') + `<div class="titulo" style="padding-top:6px"><h1>Lugares com nome</h1></div>${lugares.length ? `<div class="ajustes">${lugares.map((l, i) => aj('nomear', esc(l.nome), '', 'Mudar', `data-i="${i}" data-lat="${l.lat}" data-lon="${l.lon}"`)).join('')}</div>` : '<div class="vazio" style="padding-top:12px"><p>Abra uma viagem e toque no local de saída ou de chegada para dar um nome, como Casa ou Trabalho.</p></div>'}`;
}
function telaArquivos() {
  const fs = JSON.parse(N.arquivos());
  const nome = f => f.startsWith('viagem_') ? 'Percurso do GPS' : f.startsWith('trajeto_') ? 'Viagem automática' : f === 'trajetos.csv' ? 'Resumo das viagens' : f.startsWith('recargas') ? 'Recargas' : f === 'gastos.csv' ? 'Outros gastos' : f;
  return topo('Ajustes') + `<div class="titulo" style="padding-top:6px"><h1>Arquivos</h1><p>Ficam só neste celular. Desinstalar o app apaga tudo.</p></div>
    ${fs.length ? `<div class="bloco"><button class="bt largo" data-a="enviartudo">Enviar todos os dados</button></div><div class="ajustes">${fs.map(f => aj('arquivo', nome(f.nome), `${dia(f.t)}, ${hh(f.t)}`, nf(Math.max(1, f.tam / 1024)) + ' KB', `data-arq="${esc(f.nome)}"`)).join('')}</div>` : '<div class="vazio" style="padding-top:12px"><p>Nenhum arquivo ainda.</p></div>'}`;
}
function folhaAjuste(c) {
  const k = c === 'capacidade';
  abrirFolha(`<h2>${k ? 'Capacidade da bateria' : 'Tarifa de casa'}</h2><p class="nota">${k ? 'Capacidade útil, na ficha técnica da sua versão. Mudar recalcula todas as viagens.' : 'O valor do kWh na conta de luz, já com impostos. Divida o total da conta pelos kWh do mês.'}</p>
    <label class="campo"><span>${k ? 'Capacidade' : 'Preço do kWh'}</span><div class="entrada grande">${k ? '' : '<i>R$</i>'}<input id="a-v" inputmode="decimal" autocomplete="off" value="${k ? nf(cap(), 1) : prefs.tarifa ? nf(prefs.tarifa, 2) : ''}">${k ? '<i>kWh</i>' : ''}</div></label><p class="erro" id="a-erro" hidden></p>
    <div class="fim"><button class="bt forte largo" data-a="salvarajuste" data-c="${c}">Salvar</button><button class="txt" data-a="fechar">Cancelar</button></div>`);
}
function folhaLugar(lat, lon) {
  const p = { lat, lon }, i = lugares.findIndex(l => D.distanciaM(l, p) < 180), g = geo[lat.toFixed(3) + ',' + lon.toFixed(3)];
  abrirFolha(`<h2>Dar nome a este lugar</h2><p class="nota">${g ? esc([g.rua, g.bairro, g.cidade].filter(Boolean).join(', ')) : 'O nome vale para todas as viagens que passam por aqui.'}</p>
    <label class="campo"><span>Nome</span><div class="entrada"><input id="l-nome" maxlength="40" autocomplete="off" value="${i >= 0 ? esc(lugares[i].nome) : ''}" placeholder="Casa"></div></label>
    <div class="fim"><button class="bt forte largo" data-a="salvarlugar" data-lat="${lat}" data-lon="${lon}">Salvar nome</button>${i >= 0 ? `<button class="txt perigo" data-a="apagarlugar" data-i="${i}">Tirar o nome</button>` : '<button class="txt" data-a="fechar">Cancelar</button>'}</div>`);
}

/* ---------- conta Geely ---------- */
function telaConta() {
  const c = conta || (conta = { passo: est.conta.pronta ? 'pronta' : 'email', erro: null, ocupado: false });
  const erro = c.erro ? `<p class="erro">${esc(c.erro)}</p>` : '';
  let h = topo('Voltar') + '<div class="bloco" style="margin-top:0">';
  if (c.passo === 'email') h += `<h1 style="font-size:28px">Conectar conta Geely</h1><p class="nota" style="margin-top:6px">Use o mesmo e-mail do aplicativo da Geely. Você recebe um código, sem senha. Depois disso, o aplicativo da Geely pode pedir login de novo.</p>
    <label class="campo"><span>E-mail</span><div class="entrada"><input id="c-email" type="email" autocomplete="email" value="${esc(c.email || est.conta.email || '')}"></div></label>${erro}
    <div class="fim"><button class="bt forte largo" data-a="c-captcha" ${c.ocupado ? 'disabled' : ''}>${c.ocupado ? 'Carregando' : 'Receber código'}</button>${est.conta.logado ? '<button class="txt" data-a="c-terminar">Já entrei antes, só configurar o carro</button>' : ''}</div>`;
  if (c.passo === 'captcha') h += `<h1 style="font-size:28px">Encaixe a peça</h1><p class="nota" style="margin-top:6px">A Geely pede esta verificação antes de enviar o código.</p>
    <div class="quebra" id="quebra"><img class="fundo" src="data:image/png;base64,${c.cap.fundo}" alt="Imagem com um espaço vazio"><img class="peca" src="data:image/png;base64,${c.cap.peca}" alt="" style="width:${c.cap.lp / c.cap.lf * 100}%;top:${c.cap.y / c.cap.af * 100}%"></div>
    <input class="desliza" id="desliza" type="range" min="0" max="1000" value="0" aria-label="Posição da peça" ${c.ocupado ? 'disabled' : ''}>${c.ocupado ? '<p class="nota">Conferindo</p>' : ''}${erro}<div class="fim"><button class="txt" data-a="c-captcha">Trocar imagem</button></div>`;
  if (c.passo === 'codigo') h += `<h1 style="font-size:28px">Digite o código</h1><p class="nota" style="margin-top:6px">Enviado para ${esc(c.email)}. Pode demorar um minuto. Confira também o spam.</p>
    <label class="campo"><span>Código de 6 números</span><div class="entrada codigo"><input id="c-codigo" inputmode="numeric" autocomplete="one-time-code" maxlength="8"></div></label>${erro}
    <div class="fim"><button class="bt forte largo" data-a="c-entrar" ${c.ocupado ? 'disabled' : ''}>${c.ocupado ? esc(c.andamento || 'Entrando') : 'Conectar'}</button><button class="txt" data-a="c-email">Usar outro e-mail ou pedir outro código</button></div>`;
  if (c.passo === 'pronta') h += `<h1 style="font-size:28px">Conta conectada</h1><p class="nota" style="margin-top:6px">${esc(est.conta.email || '')}</p></div><dl class="ficha">${linha('Carro', 'Chassi final ' + esc(est.conta.final || '?'), esc(est.conta.modelo || ''))}${linha('Servidor', ({ NA: 'América do Norte', EU: 'Europa' })[est.conta.regiao] || esc(est.conta.regiao || ''))}${linha(est.carro.erro ? 'Última tentativa' : 'Última leitura', est.carro.lido ? maius(haQuanto(est.carro.lido)) : 'Nenhuma', est.carro.erro ? esc(est.carro.erro) : '')}</dl>
    <div class="bloco">${c.erro ? erro : ''}<div class="fim"><button class="bt forte largo" data-a="c-testar" ${c.ocupado ? 'disabled' : ''}>${c.ocupado ? 'Lendo o carro' : 'Ler o carro agora'}</button><button class="txt" data-a="c-terminar">Refazer a conexão com o carro</button><button class="txt" data-a="c-email">Entrar de novo</button><button class="txt perigo" data-a="c-sair">Desconectar conta</button></div>`;
  h += '</div>';
  const log = N.registro();
  return h + (log && (c.erro || c.passo === 'pronta') ? `<section class="sec"><h2>Registro técnico</h2></section><p class="registro">${esc(log)}</p>` : '');
}
function ligarCaptcha() {
  const r = $('#desliza');
  if (!r) return;
  const p = $('#quebra .peca'), c = conta.cap, max = Math.max(1, c.lf - c.lp);
  let t0 = 0, tr = [];
  const px = () => r.value / 1000 * max;
  r.addEventListener('pointerdown', () => { t0 = performance.now(); tr = [[0, 0, 0]]; });
  r.addEventListener('input', () => { if (!t0) { t0 = performance.now(); tr = [[0, 0, 0]]; } p.style.left = px() / c.lf * 100 + '%'; tr.push([Math.round(px()), 0, Math.round(performance.now() - t0)]); });
  r.addEventListener('change', () => {
    if (+r.value < 10) return;
    const passo = tr.length / 39, pts = tr.length <= 40 ? tr : Array.from({ length: 39 }, (_, i) => tr[Math.floor(i * passo)]).concat([tr[tr.length - 1]]);
    conta.ocupado = true; conta.erro = null; r.disabled = true;
    N.captchaEnviar(conta.email, Math.round(px()), Math.max(300, Math.round(performance.now() - t0)), JSON.stringify(pts));
  });
}

/* ---------- folha, aviso ---------- */
function abrirFolha(h) { folha.innerHTML = `<div class="folha" role="dialog" aria-modal="true">${h}</div>`; folha.hidden = false; $('#aviso').classList.remove('on'); const i = folha.querySelector('input'); if (i && !i.value) i.focus(); }
function fecharFolha() { folha.hidden = true; folha.innerHTML = ''; editando = null; gastoAberto = null; }
function confirmar(t, p, a, bt, extra) { abrirFolha(`<h2>${t}</h2><p class="nota">${p}</p><div class="fim"><button class="bt parar largo" data-a="${a}" ${extra}>${bt}</button><button class="txt" data-a="fechar">Cancelar</button></div>`); }
let tAviso;
function avisar(t) { const a = $('#aviso'); a.textContent = t; a.classList.add('on'); clearTimeout(tAviso); tAviso = setTimeout(() => a.classList.remove('on'), 2600); }

/* ---------- navegação ---------- */
const ABAS = [['carro', 'Carro', I.carro], ['diario', 'Diário', I.diario], ['consumo', 'Consumo', I.consumo], ['custos', 'Custos', I.custos], ['ajustes', 'Ajustes', I.ajustes]];
const TELAS = { carro: telaCarro, custos: telaCustos, diario: telaDiario, consumo: telaConsumo, ajustes: telaAjustes, viagem: () => telaViagem(rota.id), mapa: telaMapa, conta: telaConta, lugares: telaLugares, arquivos: telaArquivos };
function pintar(manterRolagem = true) {
  const y = tela.scrollTop;
  document.documentElement.dataset.tema = est.escuro ? 'escuro' : 'claro';
  tela.innerHTML = TELAS[rota.tela]();
  abas.hidden = !!marcando || !ABAS.some(a => a[0] === rota.tela);
  abas.innerHTML = ABAS.map(([k, t, i]) => `<button data-a="aba" data-t="${k}" ${k === rota.tela ? 'aria-current="page"' : ''}>${i}${t}</button>`).join('');
  tela.classList.toggle('inteira', rota.tela === 'mapa');
  if (rota.tela === 'viagem') desenharPerfil();
  if ($('#mapa')) { const v = achar(rota.id); if (v) criarMapa($('#mapa'), v, rota.tela === 'mapa'); }
  if (rota.tela === 'conta') ligarCaptcha();
  tela.scrollTop = manterRolagem ? y : 0;
}
function ir(r) { rota.y = tela.scrollTop; pilha.push(rota); rota = r; pintar(false); tela.focus({ preventScroll: true }); }
function voltar() {
  if (!folha.hidden) { fecharFolha(); return true; }
  if (marcando) { marcando = null; pintar(); return true; }
  if (pilha.length) { rota = pilha.pop(); if (rota.tela !== 'conta') conta = null; pintar(false); tela.scrollTop = rota.y || 0; return true; }
  if (rota.tela !== 'carro') { rota = { tela: 'carro' }; pintar(false); return true; }
  return false;
}

const A = {
  aba: b => { pilha = []; marcando = null; conta = null; rota = { tela: b.dataset.t }; pintar(false); },
  ir: b => ir({ tela: b.dataset.t }), voltar, fechar: fecharFolha,
  item: b => {
    const it = achar(b.dataset.id);
    if (!it) return;
    if (marcando) { if (!marcando.a || marcando.b) marcando = { a: it.id }; else if (it.id !== marcando.a) marcando.b = it.id; pintar(); return; }
    if (it.tipo === 'recarga') folhaRecarga(it); else ir({ tela: 'viagem', id: it.id });
  },
  abrir: b => { if (marcando) return A.item(b); const i = b.dataset.id; abertos.has(i) ? abertos.delete(i) : abertos.add(i); pintar(); },
  atualizar: () => { lendo = true; N.lerCarro(); vivo(true); },
  monitor: () => { if (!est.conta.pronta) return A.conectar(); N.monitor(!est.monitor.ligado); setTimeout(() => { sincronizar(true); avisar(est.monitor.ligado ? 'Registro automático ligado' : 'Registro automático desligado'); }, 350); },
  segundoplano: () => N.segundoPlano(), notificacoes: () => N.notificacoes(),
  gravar: () => { N.gravar_gps(!est.gravacao.ativa); setTimeout(() => sincronizar(true), 500); },
  anotar: () => abrirFolha(`<h2>Bateria no painel</h2><label class="campo"><span>Quanto o painel mostra agora?</span><div class="entrada grande"><input id="m-v" inputmode="numeric"><i>%</i></div></label><div class="fim"><button class="bt forte largo" data-a="salvaranotacao">Anotar</button><button class="txt" data-a="fechar">Cancelar</button></div>`),
  salvaranotacao: () => { const v = lerNum($('#m-v').value); if (!(v >= 0 && v <= 100) || v === null) return avisar('Digite um número de 0 a 100'); N.anotarBateria(v); fecharFolha(); avisar('Bateria anotada'); },
  novarecarga: b => { const d = b.dataset, c = est.carro, t = Date.now(); folhaRecarga({ id: null, t0: +d.t0 || t - D.HORA, t1: +d.t1 || t, soc0: d.s0 ? +d.s0 : null, soc1: d.s1 ? +d.s1 : c.soc, valor: null, kwhMedido: null, lugar: null, lat: d.t0 ? null : c.lat, lon: d.t0 ? null : c.lon, odo: d.t0 ? null : c.odo, auto: false }); },
  salvarrecarga: salvarRecarga,
  total: b => { total = b.dataset.v === '1'; pintar(); },
  gasto: b => { const g = gastos.find(x => x.id === b.dataset.id); if (g) folhaGasto(g); },
  novogasto: b => {
    const v = b.dataset.id ? achar(b.dataset.id) : null, p = v && (v.tipo === 'grupo' ? v.viagens[0] : v);
    folhaGasto({ id: null, categoria: 'pedagio', detalhe: null, valor: null, t: p ? Math.round((p.t0 + p.t1) / 2) : Date.now(), meses: 1, naViagem: !!p });
  },
  tipogasto: b => { gastoAberto = Object.assign({}, gastoAberto, { categoria: b.dataset.v }); folha.querySelectorAll('[data-a="tipogasto"]').forEach(x => x.setAttribute('aria-pressed', x === b)); },
  salvargasto: salvarGasto,
  apagargasto: () => { const g = gastoAberto; confirmar('Apagar este gasto?', g.meses > 1 ? `Todas as ${g.meses} parcelas saem dos custos.` : 'Ele sai dos custos.', 'apagargastosim', 'Apagar gasto', `data-id="${esc(g.id)}"`); },
  apagargastosim: b => { gastos = gastos.filter(x => x.id !== b.dataset.id); guardarGastos(); fecharFolha(); pintar(); avisar('Gasto apagado'); },
  gasolina: folhaGasolina,
  salvargasolina: () => {
    const l = lerNum($('#g-litro').value), k = lerNum($('#g-kml').value), e = $('#g-erro'), erro = t => { e.textContent = t; e.hidden = false; };
    if (!(l >= 1 && l <= 30)) return erro('Digite o preço do litro, como 6,20.');
    if (!(k >= 2 && k <= 50)) return erro('Digite quantos km por litro, como 12.');
    prefs.litro = l; prefs.kml = k; grava('prefs', prefs); fecharFolha(); pintar(); avisar('Salvo');
  },
  fatura: folhaFatura,
  salvarfatura: () => { const v = lerNum($('#f-dia').value), e = $('#f-erro'); if (v !== null && !(Number.isInteger(v) && v >= 1 && v <= 31)) { e.textContent = 'Digite um dia de 1 a 31.'; e.hidden = false; return; } prefs.fatura = v; grava('prefs', prefs); fecharFolha(); pintar(); avisar('Salvo'); },
  semfatura: () => { prefs.fatura = null; grava('prefs', prefs); fecharFolha(); pintar(); avisar('Salvo'); },
  'r-gratis': () => { $('#r-valor').value = '0,00'; },
  'r-tarifa': b => { if (b.dataset.v) $('#r-valor').value = nf(+b.dataset.v, 2); else if (prefs.tarifa) avisar('Informe a bateria antes e depois'); else { fecharFolha(); folhaAjuste('tarifa'); } },
  apagarrecarga: () => { const r = editando; confirmar('Apagar esta recarga?', 'O custo das viagens seguintes será recalculado.', 'apagarrecargasim', 'Apagar recarga', `data-id="${esc(r.id)}"`); },
  apagarrecargasim: b => { N.apagarRecarga(b.dataset.id); recalcular(); fecharFolha(); pintar(); avisar('Recarga apagada'); },
  marcar: () => { marcando = {}; abertos.clear(); pintar(); }, cancelarmarcar: () => { marcando = null; pintar(); },
  agrupar: b => folhaGrupo(+b.dataset.de, +b.dataset.ate),
  salvargrupo: b => {
    const de = +b.dataset.de, ate = +b.dataset.ate, nome = $('#g-nome').value.trim() || 'Viagem de ' + curta(de);
    if (b.dataset.id) grupos.find(g => g.id === b.dataset.id).nome = nome;
    else { grupos = grupos.filter(g => g.ate < de || g.de > ate); grupos.push({ id: 'G' + Date.now(), nome, de, ate }); }
    grava('grupos', grupos); marcando = null; recalcular(); fecharFolha(); pintar(); avisar(b.dataset.id ? 'Nome salvo' : 'Viagem agrupada');
  },
  renomear: b => { const g = grupos.find(x => x.id === b.dataset.id); folhaGrupo(g.de, g.ate, g); },
  desagrupar: b => { const g = grupos.find(x => x.id === b.dataset.id); grupos = grupos.filter(x => x !== g); grava('grupos', grupos); const v = viagens.filter(x => D.dentro(g, x)).sort((x, y) => x.t0 - y.t0)[0]; if (v) { dispensados.push(v.id); grava('dispensados', dispensados); } recalcular(); voltar(); avisar('Viagem desagrupada'); },
  dispensar: b => { dispensados.push(b.dataset.id); grava('dispensados', dispensados); pintar(); },
  nomear: b => { const la = +b.dataset.lat, lo = +b.dataset.lon; if (b.dataset.lat === 'null') return avisar('Esta viagem não tem a posição deste local'); folhaLugar(la, lo); },
  salvarlugar: b => { const n = $('#l-nome').value.trim(), p = { lat: +b.dataset.lat, lon: +b.dataset.lon }; if (!n) return avisar('Digite um nome'); lugares = lugares.filter(l => D.distanciaM(l, p) >= 180).concat([{ nome: n, lat: p.lat, lon: p.lon }]); grava('lugares', lugares); fecharFolha(); pintar(); avisar('Nome salvo'); },
  apagarlugar: b => { lugares.splice(+b.dataset.i, 1); grava('lugares', lugares); fecharFolha(); pintar(); },
  ampliar: () => ir({ tela: 'mapa', id: rota.id }), credito: () => N.creditoMapa(),
  mapa: b => N.mapa(+b.dataset.lat, +b.dataset.lon), enviar: b => N.enviar(b.dataset.arq), enviartudo: () => N.enviar(''),
  apagarviagem: b => confirmar('Apagar esta viagem?', 'Ela sai do diário e das médias. Não dá para desfazer.', 'apagarviagemsim', 'Apagar viagem', `data-id="${esc(b.dataset.id)}"`),
  apagarviagemsim: async b => { const v = achar(b.dataset.id); N.apagarArquivo(v.arquivo); fecharFolha(); await carregar(); versao = JSON.parse(N.estado()).versao; voltar(); avisar('Viagem apagada'); },
  arquivo: b => { const f = b.dataset.arq, fixo = !/^(viagem|trajeto)_/.test(f); abrirFolha(`<h2>${esc(f)}</h2><div class="fim"><button class="bt forte largo" data-a="enviar" data-arq="${esc(f)}">Enviar arquivo</button>${fixo ? '' : `<button class="txt perigo" data-a="apagararquivo" data-arq="${esc(f)}">Apagar arquivo</button>`}<button class="txt" data-a="fechar">Cancelar</button></div>`); },
  apagararquivo: async b => { N.apagarArquivo(b.dataset.arq); fecharFolha(); await carregar(); pintar(); avisar('Arquivo apagado'); },
  periodo: b => { periodo = +b.dataset.d; pintar(); },
  ajuste: b => folhaAjuste(b.dataset.c),
  salvarajuste: b => { const v = lerNum($('#a-v').value), k = b.dataset.c === 'capacidade', e = $('#a-erro'); if (v === null && !k) { prefs.tarifa = null; } else if (!(k ? v >= 10 && v <= 200 : v > 0 && v < 20)) { e.hidden = false; e.textContent = k ? 'Digite um valor entre 10 e 200 kWh.' : 'Digite o preço de 1 kWh, como 0,95.'; return; } else if (k) { N.capacidade(v); est.cfg.capacidade = v; } else prefs.tarifa = v; grava('prefs', prefs); recalcular(); fecharFolha(); pintar(); avisar('Salvo'); },
  unidade: () => { prefs.unidade = prefs.unidade === 'kwh' ? 'km' : 'kwh'; grava('prefs', prefs); pintar(); },
  conta: () => { conta = null; ir({ tela: 'conta' }); }, conectar: () => { conta = { passo: 'email', erro: null, ocupado: false }; ir({ tela: 'conta' }); },
  'c-email': () => { conta = { passo: 'email', email: conta.email, erro: null, ocupado: false }; pintar(false); },
  'c-captcha': () => { const i = $('#c-email'); if (i) conta.email = i.value.trim(); if (!/.+@.+\..+/.test(conta.email || '')) { conta.erro = 'Digite o e-mail da conta Geely.'; return pintar(); } conta.erro = null; conta.ocupado = true; pintar(); N.captcha(); },
  'c-entrar': () => { const c = $('#c-codigo').value.trim(); if (c.length < 4) { conta.erro = 'Digite o código que chegou no e-mail.'; return pintar(); } conta.ocupado = true; conta.erro = null; pintar(); N.entrar(conta.email, c); },
  'c-terminar': () => { conta.passo = est.conta.pronta ? 'pronta' : 'email'; conta.ocupado = true; conta.erro = null; pintar(); N.configurarCarro(); },
  'c-testar': () => { conta.ocupado = true; conta.erro = null; pintar(); N.testar(); },
  'c-sair': () => confirmar('Desconectar a conta Geely?', 'O registro automático para. As viagens e recargas já gravadas continuam no diário.', 'c-sairsim', 'Desconectar', ''),
  'c-sairsim': () => { N.sair(); fecharFolha(); sincronizar(false); conta = { passo: 'email', erro: null, ocupado: false }; pintar(false); },
};
document.addEventListener('click', e => {
  if (e.target === folha) return fecharFolha();
  const b = e.target.closest('[data-a]');
  if (b && !b.disabled && A[b.dataset.a]) A[b.dataset.a](b);
});
document.addEventListener('keydown', e => { if (e.key === 'Enter' && e.target.tagName === 'INPUT') { const f = e.target.closest('.folha, .bloco'), b = f && f.querySelector('.fim .bt'); if (b) { e.preventDefault(); b.click(); } } });

/* ---------- vivo: o Android avisa e a tela acompanha ---------- */
let vivoAnt = '';
function vivo(forcar) {
  const el = $('#topo-vivo');
  if (rota.tela !== 'carro' || !el) return;
  const h = htmlVivo();
  if (forcar || h !== vivoAnt) { el.innerHTML = h; vivoAnt = h; }
}
async function sincronizar(repintar) {
  const antes = est;
  est = JSON.parse(N.estado());
  const mudouTema = antes.escuro !== est.escuro;
  if (est.versao !== versao) { versao = est.versao; await carregar(); repintar = true; }
  if (antes.carro.lido !== est.carro.lido || est.carro.erro) lendo = false;
  const mudou = mudouTema || ['soc', 'odo', 'lat', 'ligado'].some(k => antes.carro[k] !== est.carro[k]) || antes.monitor.ligado !== est.monitor.ligado || antes.conta.pronta !== est.conta.pronta || antes.gravacao.ativa !== est.gravacao.ativa || JSON.stringify(antes.permissoes) !== JSON.stringify(est.permissoes);
  if ((repintar || mudou) && rota.tela !== 'conta' && rota.tela !== 'mapa') pintar(); else vivo();
}
let tGeo;
window.doAndroid = ev => {
  if (ev.tipo === 'endereco') { if (ev.dados) { geo[ev.chave] = ev.dados; clearTimeout(tGeo); tGeo = setTimeout(() => { grava('geo', geo); if (folha.hidden && rota.tela !== 'conta' && rota.tela !== 'mapa') pintar(); }, 400); } return; }
  if (ev.tipo === 'abrir') { const abre = () => { const r = recargas.find(x => x.id === ev.recarga); if (r) { pilha = []; rota = { tela: 'diario' }; pintar(false); folhaRecarga(r); } }; return carregou ? sincronizar(true).then(abre) : void (pendente = abre); }
  if (ev.tipo === 'retomar') return void sincronizar(true);
  if (!conta || rota.tela !== 'conta') return;
  if (ev.tipo === 'captcha') { conta.ocupado = false; if (ev.erro) conta.erro = ev.erro; else { conta.passo = 'captcha'; conta.cap = ev; if (!conta.repetindo) conta.erro = null; conta.repetindo = false; } }
  if (ev.tipo === 'captcha-erro') { conta.erro = ev.erro; conta.ocupado = true; conta.repetindo = true; setTimeout(() => N.captcha(), 900); }
  if (ev.tipo === 'codigo') { conta.ocupado = false; if (ev.erro) { conta.erro = ev.erro; conta.passo = 'email'; } else { conta.passo = 'codigo'; conta.erro = null; } }
  if (ev.tipo === 'andamento') { conta.andamento = ev.texto; }
  if (ev.tipo === 'conectado') { est = JSON.parse(N.estado()); conta.ocupado = false; if (ev.erro) conta.erro = ev.erro; else { conta.erro = null; conta.passo = 'pronta'; if (ev.novo && !est.monitor.ligado) N.monitor(true); avisar(ev.texto || 'Conta conectada'); } }
  const foco = document.activeElement && document.activeElement.id, val = foco && $('#' + foco).value;
  pintar();
  if (foco && $('#' + foco)) { $('#' + foco).value = val; $('#' + foco).focus(); }
};
let pendente = null;
window.voltarTela = () => voltar();

versao = est.versao;
pintar(false);
carregar().then(() => { pintar(false); if (pendente) { pendente(); pendente = null; } });
setInterval(() => { if (!document.hidden && folha.hidden) sincronizar(false); }, 3000);
let larguraAnt = innerWidth;
window.addEventListener('resize', () => { if (innerWidth !== larguraAnt && (rota.tela === 'viagem' || rota.tela === 'mapa')) { larguraAnt = innerWidth; pintar(); } });
})();

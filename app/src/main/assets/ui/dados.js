/* Dados do diário: lê os arquivos gravados pelo app e monta viagens, recargas, grupos e custos.
   Sem acesso à tela: tudo aqui é função pura, testável fora do celular. */
(function (raiz) {
'use strict';

const MIN = 60000;
const HORA = 3600000;

const num = v => (v === '' || v === undefined || v === null || !isFinite(+v)) ? null : +v;
const hora = v => { const t = v ? Date.parse(v) : NaN; return isNaN(t) ? null : t; };
const soma = (xs, f) => xs.reduce((a, x) => a + (f(x) || 0), 0);

function tabela(texto) {
  const linhas = texto.split('\n').filter(l => l.trim());
  if (!linhas.length) return [];
  const cab = linhas[0].split(',');
  return linhas.slice(1).map(l => {
    const c = l.split(','), o = {};
    for (let i = 0; i < cab.length; i++) o[cab[i]] = c[i];
    return o;
  });
}

/* ---------- viagens do registro automático ---------- */

function lerTrajeto(texto) {
  return tabela(texto).map(r => ({
    t: hora(r.hora_carro) || hora(r.lida_em), lida: hora(r.lida_em), evento: r.evento,
    soc: num(r.soc_pct), odo: num(r.odometro_km), autonomia: num(r.autonomia_km),
    lat: num(r.lat), lon: num(r.lon), alt: num(r.alt_m), v: num(r.vel_carro_kmh),
    bordo: num(r.consumo_trajeto_kwh100) || num(r.consumo_medio_kwh100),
  })).filter(a => a.t && a.odo !== null);
}

function variacaoAltitude(alts) {
  let ref = null, sobe = 0, desce = 0;
  for (const a of alts) {
    if (a === null || a === undefined) continue;
    if (ref === null) ref = a;
    else if (a - ref >= 3) { sobe += a - ref; ref = a; }
    else if (ref - a >= 3) { desce += ref - a; ref = a; }
  }
  return { sobe, desce };
}

/* Pontos de % que entraram pelo cabo com o carro parado no meio da viagem. */
function recarregado(pontos) {
  let total = 0, i = 1;
  while (i < pontos.length) {
    let j = i;
    while (j + 1 < pontos.length && pontos[j + 1].odo - pontos[i].odo <= 0.3) j++;
    const socs = pontos.slice(i, j + 1).map(p => p.soc).filter(s => s !== null);
    if (socs.length && pontos[i].soc !== null) {
      const sobe = Math.max(...socs) - pontos[i].soc;
      if (sobe >= 2) total += sobe;
    }
    i = j + 1;
  }
  return total;
}

/* amostras[0] é a última leitura com o carro parado antes de sair. */
function montarViagem(id, arquivo, amostras, origem) {
  if (amostras.length < 2) return null;
  const ini = amostras[0];
  const vistos = new Set();
  const mov = amostras.slice(1).filter(a => {
    const k = a.t + '|' + a.odo;
    if (vistos.has(k)) return false;
    vistos.add(k);
    return true;
  });
  const odoFim = mov[mov.length - 1].odo;
  const iFim = mov.findIndex(a => a.odo >= odoFim - 0.01);
  const fim = mov[iFim], pri = mov[0];
  const km = Math.max(0, fim.odo - ini.odo);
  if (km < 0.3) return null;

  const horas = (fim.t - pri.t) / HORA, kmJanela = fim.odo - pri.odo;
  const media = horas > 0.03 && kmJanela > 0.5 ? kmJanela / horas : null;
  const saida = Math.min(pri.t, Math.max(ini.lida || ini.t, pri.t - (pri.odo - ini.odo) / (media || 25) * HORA));

  const ate = mov.slice(0, iFim + 1);
  const socs0 = [ini.soc, pri.soc].filter(s => s !== null);
  const soc0 = socs0.length ? Math.max(...socs0) : null, soc1 = fim.soc;
  const entrou = recarregado([ini, ...ate]);
  const pontos = [{ t: saida, km: 0, soc: soc0, alt: ini.alt, lat: ini.lat, lon: ini.lon, v: null }]
    .concat(ate.filter(a => a.odo > ini.odo + 0.01)
      .map(a => ({ t: a.t, km: a.odo - ini.odo, soc: a.soc, alt: a.alt, lat: a.lat, lon: a.lon, v: a.v })));
  let vao = 0;
  for (let i = 1; i < pontos.length; i++) vao = Math.max(vao, (pontos[i].t - pontos[i - 1].t) / MIN);
  const va = variacaoAltitude(pontos.map(p => p.alt));
  return {
    tipo: 'viagem', id, arquivo, origem, t0: saida, t1: fim.t, km, soc0, soc1, entrou,
    gasto: soc0 !== null && soc1 !== null ? soc0 - soc1 + entrou : null,
    media: (fim.t - saida) > 2 * MIN ? km / ((fim.t - saida) / HORA) : media,
    sobe: va.sobe, desce: va.desce, vao, bordo: fim.bordo || null,
    de: { lat: ini.lat, lon: ini.lon }, ate: { lat: fim.lat, lon: fim.lon },
    pontos, gps: null, vmax: null, gravacao: null,
  };
}

/* ---------- gravações com o GPS do celular ---------- */

function lerGravacao(arquivo, texto) {
  const gps = [], nuvem = [], manual = [];
  let ultimo = null, vmax = null, t0 = null, t1 = null, visto = null;
  for (const r of tabela(texto)) {
    const t = hora(r.timestamp);
    if (!t) continue;
    if (t0 === null) t0 = t;
    t1 = t;
    const km = num(r.distancia_km), lat = num(r.lat), v = num(r.vel_gps_kmh);
    if (v !== null) vmax = Math.max(vmax || 0, v);
    if (lat !== null && km !== null && (ultimo === null || km - ultimo.km >= 0.03 || t - ultimo.t > 5 * MIN)) {
      ultimo = { t, km, lat, lon: num(r.lon), alt: num(r.altitude_suave_m), v };
      gps.push(ultimo);
    }
    if (r.hora_nuvem && r.hora_nuvem !== visto && num(r.odometro_nuvem_km) !== null) {
      visto = r.hora_nuvem;
      nuvem.push({ t: hora(r.hora_nuvem), lida: t, soc: num(r.soc_nuvem_pct), odo: num(r.odometro_nuvem_km),
        autonomia: num(r.autonomia_nuvem_km), lat: num(r.lat_nuvem), lon: num(r.lon_nuvem), alt: num(r.alt_nuvem), v: null, bordo: null });
    }
    const m = num(r.bateria_carro_pct) || num(r.bateria_manual_pct);
    if (m !== null && m !== undefined && m !== 0) manual.push({ t, soc: m });
  }
  return { arquivo, t0, t1, km: ultimo ? ultimo.km : 0, gps, nuvem, manual, vmax };
}

/* Usa o GPS numa viagem só se o celular fez de fato boa parte do caminho. */
function anexarGps(v, g) {
  const seg = g.gps.filter(p => p.t >= v.t0 - 5 * MIN && p.t <= v.t1 + 5 * MIN);
  if (seg.length < 5) return false;
  const base = seg[0].km, kmGps = seg[seg.length - 1].km - base;
  if (kmGps < 0.4 * v.km) return false;
  const cobriu = Math.min(1, kmGps / v.km);
  const escala = cobriu > 0.85 ? v.km / kmGps : 1;
  const desloca = cobriu > 0.85 ? 0 : kmNoTempo(v, seg[0].t);
  v.gps = seg.map(p => ({ t: p.t, km: Math.min(v.km, desloca + (p.km - base) * escala), lat: p.lat, lon: p.lon, alt: p.alt, v: p.v }));
  v.gravacao = g.arquivo;
  v.vmax = Math.max(...seg.map(p => p.v || 0)) || null;
  const va = variacaoAltitude(seg.map(p => p.alt));
  v.sobe = va.sobe; v.desce = va.desce;
  return true;
}

function interpolar(pontos, chave, x, valor) {
  const ps = pontos.filter(p => p[valor] !== null && p[valor] !== undefined);
  if (!ps.length) return null;
  if (x <= ps[0][chave]) return ps[0][valor];
  for (let i = 1; i < ps.length; i++) {
    if (x <= ps[i][chave]) {
      const a = ps[i - 1], b = ps[i], d = b[chave] - a[chave];
      return d > 0 ? a[valor] + (b[valor] - a[valor]) * (x - a[chave]) / d : b[valor];
    }
  }
  return ps[ps.length - 1][valor];
}
const kmNoTempo = (v, t) => interpolar(v.pontos, 't', t, 'km') || 0;

function viagemDaGravacao(g) {
  const n = g.nuvem;
  if (n.length > 1 && n[n.length - 1].odo - n[0].odo >= 0.5) {
    let i = 0;
    while (i + 1 < n.length && n[i + 1].odo - n[0].odo < 0.05) i++;
    return montarViagem('g:' + g.arquivo, g.arquivo, n.slice(i), 'gravacao');
  }
  if (g.km < 0.5 || g.gps.length < 2) return null;
  const m = g.manual, a = g.gps[0], b = g.gps[g.gps.length - 1];
  const soc0 = m.length ? m[0].soc : null, soc1 = m.length > 1 ? m[m.length - 1].soc : null;
  const va = variacaoAltitude(g.gps.map(p => p.alt));
  return {
    tipo: 'viagem', id: 'g:' + g.arquivo, arquivo: g.arquivo, origem: 'gravacao', t0: a.t, t1: b.t, km: g.km,
    soc0, soc1, entrou: 0, gasto: soc0 !== null && soc1 !== null ? soc0 - soc1 : null,
    media: b.t > a.t ? g.km / ((b.t - a.t) / HORA) : null, sobe: va.sobe, desce: va.desce, vao: 0, bordo: null,
    de: { lat: a.lat, lon: a.lon }, ate: { lat: b.lat, lon: b.lon },
    pontos: m.map(x => ({ t: x.t, km: interpolar(g.gps, 't', x.t, 'km'), soc: x.soc, alt: null, lat: null, lon: null, v: null })),
    gps: g.gps, vmax: g.vmax, gravacao: g.arquivo,
  };
}

function juntar(viagens, gravacoes) {
  const todas = viagens.slice();
  for (const g of gravacoes) {
    if (!g.t0) continue;
    const mesmas = todas.filter(v => v.origem === 'monitor' && v.t0 < g.t1 && v.t1 > g.t0);
    if (mesmas.length) { mesmas.forEach(v => anexarGps(v, g)); continue; }
    const v = viagemDaGravacao(g);
    if (v) { if (!v.gps) anexarGps(v, g); todas.push(v); }
  }
  return todas;
}

/* ---------- recargas, custo ---------- */

function montarRecarga(c) {
  const v = k => c[k] === undefined || c[k] === null || c[k] === '' ? null : c[k];
  return { tipo: 'recarga', id: c.id, t0: +c.inicio, t1: +(v('fim') || c.inicio), soc0: num(v('soc0')), soc1: num(v('soc1')),
    kwhMedido: num(v('kwh')), valor: num(v('valor')), lugar: v('lugar'), lat: num(v('lat')), lon: num(v('lon')), odo: num(v('odo')), auto: !!c.auto };
}

/* Percorre o tempo levando o preço médio da energia que está na bateria. */
function calcularEnergia(itens, cap, tarifa) {
  const ordem = itens.slice().sort((a, b) => a.t0 - b.t0);
  let preco = tarifa || null;
  for (const it of ordem) {
    if (it.tipo === 'recarga') {
      const ganho = it.soc0 !== null && it.soc1 !== null ? Math.max(0, it.soc1 - it.soc0) / 100 * cap : null;
      it.kwh = ganho;
      it.precoKwh = it.valor !== null && (it.kwhMedido || ganho) ? it.valor / (it.kwhMedido || ganho) : null;
      if (it.valor !== null && ganho) {
        const antes = it.soc0 / 100 * cap;
        preco = preco === null ? it.valor / ganho : (antes * preco + it.valor) / (antes + ganho);
      }
    } else {
      it.kwh = it.gasto === null ? null : it.gasto / 100 * cap;
      it.custo = it.kwh !== null && preco !== null ? it.kwh * preco : null;
    }
  }
  return preco;
}

/* Margem do consumo: cada ponta da bateria vem em % inteiro, então o gasto real varia ±1 ponto. */
function margem(v, cap) {
  if (v.gasto === null || v.km <= 0) return null;
  const k = cap / v.km;
  return { min: Math.max(0, v.gasto - 1) * k, max: (v.gasto + 1) * k };
}

/* ---------- custos: economia, mês ou fatura, outros gastos ---------- */

const diasNoMes = (a, m) => new Date(a, m + 1, 0).getDate();
const noDia = (a, m, dia) => { const d = new Date(a, m, 1); return new Date(d.getFullYear(), d.getMonth(), Math.min(dia, diasNoMes(d.getFullYear(), d.getMonth()))).getTime(); };

/* Mês do calendário (dia 1) ou fatura, que recomeça no dia do fechamento. fim é o começo da seguinte. */
function cicloDe(t, dia) {
  const d = new Date(t), a = d.getFullYear(), m = d.getMonth(), n = t < noDia(a, m, dia) ? m - 1 : m;
  return { ini: noDia(a, n, dia), fim: noDia(a, n + 1, dia) };
}

/* Um gasto que se repete vira um lançamento por mês, no mesmo dia. */
function parcelas(g) {
  const d = new Date(g.t), n = Math.max(1, g.meses || 1);
  return Array.from({ length: n }, (_, i) => ({
    tipo: 'gasto', gasto: g, valor: g.valor, n: i + 1, de: n,
    t: i ? noDia(d.getFullYear(), d.getMonth() + i, d.getDate()) + 12 * HORA : g.t,
  }));
}

function ciclos(viagens, recargas, gastos, dia, agora) {
  const m = new Map(), limite = cicloDe(agora, dia).fim;
  const em = t => {
    const c = cicloDe(t, dia);
    if (!m.has(c.ini)) m.set(c.ini, { ini: c.ini, fim: c.fim, atual: agora >= c.ini && agora < c.fim, viagens: [], recargas: [], gastos: [] });
    return m.get(c.ini);
  };
  viagens.forEach(v => em(v.t1).viagens.push(v));
  recargas.forEach(r => em(r.t1).recargas.push(r));
  gastos.forEach(g => parcelas(g).forEach(p => { if (p.t < limite) em(p.t).gastos.push(p); }));
  return [...m.values()].sort((a, b) => b.ini - a.ini).map(c => Object.assign(c, {
    km: soma(c.viagens, v => v.km), kwh: soma(c.recargas, r => r.kwhMedido || r.kwh),
    energia: soma(c.recargas, r => r.valor), semValor: c.recargas.filter(r => r.valor === null), outros: soma(c.gastos, g => g.valor),
  }));
}

/* Compara a energia usada nas viagens com a gasolina que outro carro gastaria nos mesmos km. */
function economia(viagens, desde, litro, kml) {
  const vs = viagens.filter(v => v.t1 >= desde), sabe = vs.filter(v => v.custo !== null && v.custo !== undefined);
  const km = soma(sabe, v => v.km), eletrico = soma(sabe, v => v.custo);
  const gasolina = litro && kml ? km / kml * litro : null;
  return { km, eletrico, gasolina, poupou: gasolina === null ? null : gasolina - eletrico, deFora: soma(vs, v => v.km) - km };
}

const gastosDaViagem = (gastos, v) => gastos.filter(g => g.naViagem && g.t >= v.t0 - 1000 && g.t <= v.t1 + 1000);

/* ---------- grupos ---------- */

const dentro = (g, it) => it.t0 >= g.de - 1000 && it.t1 <= g.ate + 1000;

function montarGrupo(g, itens) {
  const its = itens.slice().sort((a, b) => a.t0 - b.t0);
  const vs = its.filter(i => i.tipo === 'viagem'), rs = its.filter(i => i.tipo === 'recarga');
  const sabe = vs.filter(v => v.gasto !== null);
  const p = its[0], u = its[its.length - 1];
  return {
    tipo: 'grupo', id: g.id, nome: g.nome, t0: p.t0, t1: u.t1, soc0: p.soc0, soc1: u.soc1, itens: its, viagens: vs, recargas: rs,
    km: soma(vs, v => v.km), gasto: sabe.length ? soma(sabe, v => v.gasto) : null, kwh: sabe.length ? soma(sabe, v => v.kwh) : null,
    kmMedido: soma(sabe, v => v.km),
    custo: vs.length && vs.every(v => v.custo !== null) ? soma(vs, v => v.custo) : null,
    pago: rs.length && rs.every(r => r.valor !== null) ? soma(rs, r => r.valor) : null,
    movimento: soma(vs, v => v.t1 - v.t0), sobe: soma(vs, v => v.sobe), desce: soma(vs, v => v.desce),
    media: null,
  };
}

/* Lista do diário, da mais nova para a mais velha, com os grupos no lugar dos itens. */
function montarDiario(itens, grupos) {
  const livres = [], porGrupo = new Map();
  for (const it of itens) {
    const g = grupos.find(x => dentro(x, it));
    if (!g) livres.push(it);
    else { if (!porGrupo.has(g)) porGrupo.set(g, []); porGrupo.get(g).push(it); }
  }
  for (const [g, its] of porGrupo) {
    const vs = its.filter(i => i.tipo === 'viagem');
    if (its.length > 1 && vs.length) {
      const m = montarGrupo(g, its);
      m.media = m.movimento > 0 ? m.km / (m.movimento / HORA) : null;
      livres.push(m);
    } else livres.push(...its);
  }
  return livres.sort((a, b) => b.t1 - a.t1 || b.t0 - a.t0);
}

/* Trechos longos seguidos, com paradas curtas, que ainda não foram agrupados. */
function sugerirGrupo(diario, dispensados) {
  const asc = diario.slice().reverse();
  let seq = [], melhor = null;
  const fechar = () => {
    const vs = seq.filter(i => i.tipo === 'viagem');
    if (vs.length > 1 && soma(vs, v => v.km) >= 80 && !dispensados.includes(vs[0].id)) {
      const a = seq.indexOf(vs[0]), b = seq.lastIndexOf(vs[vs.length - 1]);
      melhor = seq.slice(a, b + 1);
    }
    seq = [];
  };
  for (const it of asc) {
    const ant = seq[seq.length - 1];
    if (it.tipo === 'grupo') { fechar(); continue; }
    if (ant && it.t0 - ant.t1 > 2.5 * HORA) fechar();
    seq.push(it);
  }
  fechar();
  return melhor;
}

/* A bateria subiu entre dois itens e nenhuma recarga explica: provavelmente faltou registrar. */
function recargaFaltando(antigo, novo) {
  if (!antigo || !novo || antigo.soc1 === null || novo.soc0 === null) return null;
  if (novo.soc0 - antigo.soc1 < 4) return null;
  return { t0: antigo.t1, t1: novo.t0, soc0: antigo.soc1, soc1: novo.soc0 };
}

/* ---------- análises ---------- */

/* Km por ponto de bateria nas viagens mais recentes. */
function ritmo(viagens) {
  let km = 0, gasto = 0;
  for (const v of viagens.slice().sort((a, b) => b.t1 - a.t1)) {
    if (v.gasto === null) continue;
    km += v.km; gasto += v.gasto;
    if (km >= 400) break;
  }
  return { km, gasto, kmPorPonto: km >= 40 && gasto >= 10 ? km / gasto : null };
}

const FAIXAS = [
  { id: 'cidade', nome: 'Cidade', dica: 'média até 35 km/h', ok: m => m < 35 },
  { id: 'misto', nome: 'Misto', dica: 'média de 35 a 65 km/h', ok: m => m >= 35 && m < 65 },
  { id: 'estrada', nome: 'Estrada', dica: 'média acima de 65 km/h', ok: m => m >= 65 },
];

function consumoPorFaixa(viagens) {
  const vs = viagens.filter(v => v.gasto !== null && v.media !== null);
  return FAIXAS.map(f => {
    const x = vs.filter(v => f.ok(v.media));
    const km = soma(x, v => v.km), gasto = soma(x, v => v.gasto);
    return { id: f.id, nome: f.nome, dica: f.dica, n: x.length, km, gasto, confiavel: km >= 20 && gasto >= 8 };
  });
}

/* Divide uma viagem longa em partes, para mostrar onde a bateria foi. */
function partes(v, cap) {
  if (v.gasto === null || v.entrou > 0) return [];
  const n = Math.min(6, Math.floor(v.gasto / 8));
  if (n < 2) return [];
  const alts = v.gps || v.pontos, out = [];
  for (let i = 0; i < n; i++) {
    const a = v.km * i / n, b = v.km * (i + 1) / n;
    const s0 = interpolar(v.pontos, 'km', a, 'soc'), s1 = interpolar(v.pontos, 'km', b, 'soc');
    const t0 = interpolar(v.gps || v.pontos, 'km', a, 't'), t1 = interpolar(v.gps || v.pontos, 'km', b, 't');
    const h = [interpolar(alts, 'km', a, 'alt'), ...alts.filter(p => p.km > a && p.km < b).map(p => p.alt), interpolar(alts, 'km', b, 'alt')];
    const va = variacaoAltitude(h);
    const semSinal = v.pontos.some((p, k) => k && p.t - v.pontos[k - 1].t > 10 * MIN && v.pontos[k - 1].km < b && p.km > a);
    out.push({ a, b, gasto: s0 - s1, consumo: (s0 - s1) * cap / (b - a), media: t1 > t0 ? (b - a) / ((t1 - t0) / HORA) : null, sobe: va.sobe, desce: va.desce, semSinal });
  }
  return out;
}

function distanciaM(a, b) {
  const r = Math.PI / 180, x = (b.lon - a.lon) * r * Math.cos((a.lat + b.lat) / 2 * r), y = (b.lat - a.lat) * r;
  return Math.sqrt(x * x + y * y) * 6371000;
}

raiz.Dados = { MIN, HORA, cicloDe, parcelas, ciclos, economia, gastosDaViagem, lerTrajeto, lerGravacao, montarViagem, juntar, montarRecarga, calcularEnergia, margem, montarDiario, sugerirGrupo,
  recargaFaltando, ritmo, consumoPorFaixa, partes, interpolar, distanciaM, soma, dentro };
})(typeof window !== 'undefined' ? window : globalThis);

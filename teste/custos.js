// Confere as contas de custos com números conhecidos: node teste/custos.js
process.env.TZ = 'America/Recife';
require('../app/src/main/assets/ui/dados.js');
const D = globalThis.Dados, T = (a, m, d, h = 12) => new Date(a, m - 1, d, h).getTime();
let falhas = 0;
const ok = (n, a, b) => { const c = typeof b === 'number' ? Math.abs(a - b) < 1e-6 : JSON.stringify(a) === JSON.stringify(b); if (!c) falhas++; console.log((c ? 'OK   ' : 'ERRO ') + n + (c ? '' : `: deu ${JSON.stringify(a)}, esperado ${JSON.stringify(b)}`)); };
const dd = t => { const d = new Date(t); return `${d.getFullYear()}-${d.getMonth() + 1}-${d.getDate()}`; };
const faixa = (t, dia) => { const c = D.cicloDe(t, dia); return dd(c.ini) + ' ' + dd(c.fim); };

ok('mês do calendário', faixa(T(2026, 12, 29), 1), '2026-12-1 2027-1-1');
ok('primeiro instante do mês', faixa(new Date(2026, 11, 1).getTime(), 1), '2026-12-1 2027-1-1');
ok('fatura depois do fechamento', faixa(T(2026, 12, 29), 11), '2026-12-11 2027-1-11');
ok('fatura antes do fechamento', faixa(T(2026, 12, 5), 11), '2026-11-11 2026-12-11');
ok('no dia do fechamento já é a próxima', faixa(T(2026, 12, 11, 0), 11), '2026-12-11 2027-1-11');
ok('fatura vira o ano', faixa(T(2027, 1, 3), 11), '2026-12-11 2027-1-11');
ok('dia 31 em mês de 30', faixa(T(2026, 4, 30), 31), '2026-4-30 2026-5-31');
ok('dia 31 em fevereiro', faixa(T(2027, 3, 1), 31), '2027-2-28 2027-3-31');
ok('fatura do dia 31 em janeiro', faixa(T(2027, 2, 10), 31), '2027-1-31 2027-2-28');

ok('parcelas no dia 31', D.parcelas({ t: T(2026, 12, 31), valor: 10, meses: 3 }).map(p => dd(p.t)), ['2026-12-31', '2027-1-31', '2027-2-28']);
ok('gasto único', D.parcelas({ t: T(2026, 12, 5), valor: 10 }).length, 1);

const V = (t, km, custo) => ({ t0: t - 36e5, t1: t, km, custo }), R = (t, valor, kwh, kwhMedido = null) => ({ t0: t, t1: t, valor, kwh, kwhMedido });
const cs = D.ciclos([V(T(2026, 12, 20), 100, 15), V(T(2026, 12, 2), 50, 8)], [R(T(2026, 12, 21), 40, 20, 22), R(T(2026, 12, 22), null, 10), R(T(2026, 12, 3), 18, 12)],
  [{ t: T(2026, 11, 15), valor: 200, meses: 10 }, { t: T(2026, 12, 24), valor: 12.8, meses: 1 }], 11, T(2026, 12, 29));
ok('duas faturas, sem parcelas futuras', cs.map(c => dd(c.ini)), ['2026-12-11', '2026-11-11']);
ok('energia da atual', cs[0].energia, 40); ok('kWh usa o carregador quando há', cs[0].kwh, 32); ok('recarga sem valor é contada', cs[0].semValor.length, 1);
ok('outros da atual', cs[0].outros, 212.8); ok('km da atual', cs[0].km, 100); ok('só a atual é atual', cs.map(c => c.atual), [true, false]);
ok('energia da anterior', cs[1].energia, 18); ok('outros da anterior', cs[1].outros, 200);

const e = D.economia([V(T(2026, 12, 20), 382, 50.73), V(T(2026, 12, 21), 10, null), V(T(2026, 10, 1), 999, 99)], T(2026, 11, 29), 6.2, 12);
ok('gasolina: 382 km a 12 km/L e R$ 6,20', Math.round(e.gasolina * 100), 19737); ok('poupou', Math.round(e.poupou * 100), 14664); ok('viagem sem custo fica fora', [e.km, e.deFora], [382, 10]);
ok('sem preço não compara', D.economia([V(T(2026, 12, 20), 10, 1)], 0, null, 12).poupou, null);

const v = { t0: 1000000, t1: 2000000 }, G = (t, naViagem) => ({ t, naViagem, valor: 5 });
ok('pedágio só entra na viagem dele', D.gastosDaViagem([G(1500000, true), G(1500000, false), G(3000000, true)], v).length, 1);
console.log(falhas ? falhas + ' falha(s)' : 'tudo certo'); process.exit(falhas ? 1 : 0);

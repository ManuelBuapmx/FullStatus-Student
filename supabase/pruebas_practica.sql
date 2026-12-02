-- Exámenes de PRÁCTICA («Materia · Unidad N · Prueba»): se contestan una sola vez por alumno, dan el puntaje
-- al final y NO guardan resultado (no tocan `resultados` ni los intentos). Solo se registra que el alumno
-- ya la hizo, en `pruebas_realizadas`, sin puntaje.
--
-- ANTES DE EJECUTAR en el SQL Editor de Supabase, confirma que existan estas columnas (se asumieron):
--   materias(id, nombre, activa, abre_en, cierra_en)
--   preguntas(materia_id, orden, texto, opciones, contexto, seccion, correcta, activa)
--   alumnos(matricula)
-- Si alguna se llama distinto, ajústala aquí. No se revisa `solo_asignados` (una prueba es para todos).

create table if not exists public.pruebas_realizadas (
  matricula  text   not null,
  materia_id bigint not null,
  hecha_en   timestamptz not null default now(),
  primary key (matricula, materia_id)
);
alter table public.pruebas_realizadas enable row level security;   -- sin políticas: solo las funciones la usan

create or replace function public._prueba_valida(p_matricula text, p_materia_id bigint)
returns void language plpgsql security definer set search_path = public as $$
declare m record;
begin
  if not exists (select 1 from alumnos where matricula = p_matricula) then
    raise exception 'Matrícula no válida';
  end if;
  select * into m from materias where id = p_materia_id;
  if not found or m.nombre !~* '[·-]\s*prueba(\s*[·-].*)?$' then
    raise exception 'Examen no disponible (no_es_prueba)';
  end if;
  if not coalesce(m.activa, true) then raise exception 'Examen no disponible (desactivado)'; end if;
  if m.abre_en is not null and now() < m.abre_en then raise exception 'Examen no disponible (aun_no_abre)'; end if;
  if m.cierra_en is not null and now() >= m.cierra_en then raise exception 'Examen no disponible (cerrado)'; end if;
end $$;

-- ¿Ya la hizo? (para avisar antes de empezar)
create or replace function public.prueba_ya_hecha(p_matricula text, p_materia_id bigint)
returns boolean language plpgsql security definer set search_path = public as $$
begin
  perform _prueba_valida(p_matricula, p_materia_id);
  return exists (select 1 from pruebas_realizadas where matricula = p_matricula and materia_id = p_materia_id);
end $$;

-- Preguntas SIN la respuesta correcta.
create or replace function public.obtener_preguntas_prueba(p_matricula text, p_materia_id bigint)
returns table (texto text, opciones jsonb, contexto text, seccion text)
language plpgsql security definer set search_path = public as $$
begin
  perform _prueba_valida(p_matricula, p_materia_id);
  if exists (select 1 from pruebas_realizadas where matricula = p_matricula and materia_id = p_materia_id) then
    raise exception 'Intento ya utilizado';
  end if;
  return query
    select q.texto::text, to_jsonb(q.opciones), q.contexto::text, q.seccion::text
    from preguntas q
    where q.materia_id = p_materia_id and coalesce(q.activa, true)
    order by q.orden;
end $$;

-- Califica, marca la prueba como hecha y devuelve solo el puntaje. No guarda respuestas ni calificación.
create or replace function public.calificar_prueba(p_matricula text, p_materia_id bigint, p_respuestas jsonb)
returns jsonb language plpgsql security definer set search_path = public as $$
declare correctas int := 0; total int := 0; r record; resp int;
begin
  perform _prueba_valida(p_matricula, p_materia_id);
  insert into pruebas_realizadas (matricula, materia_id) values (p_matricula, p_materia_id)
    on conflict do nothing;
  if not found then raise exception 'Intento ya utilizado'; end if;
  for r in
    select q.correcta from preguntas q
    where q.materia_id = p_materia_id and coalesce(q.activa, true)
    order by q.orden
  loop
    resp := coalesce((p_respuestas ->> total)::int, -1);
    total := total + 1;
    if resp = r.correcta then correctas := correctas + 1; end if;
  end loop;
  return jsonb_build_object('correctas', correctas, 'total', total);
end $$;

revoke all on function public._prueba_valida(text, bigint) from public, anon, authenticated;
grant execute on function public.prueba_ya_hecha(text, bigint)                to anon, authenticated;
grant execute on function public.obtener_preguntas_prueba(text, bigint)       to anon, authenticated;
grant execute on function public.calificar_prueba(text, bigint, jsonb)        to anon, authenticated;

-- Data for the load tests of the library: 500 authors and 5000 books. ../load.sh applies it, and it can run any number of times.
-- The keys are far above those of the application, which come from sequences that start at 1.
-- The titles have no "a": smoke.sh and feature.sh search for it, and must not get 5000 books back.
-- To remove it: delete from book_authors where book_pk > 1000000; delete from book where pk > 1000000; delete from author where author_number > 1000000;
begin;
insert into author (author_number, name, bio, version)
select 1000000 + n, 'Autor ' || lpad(n::text, 3, '0'), 'Dados dos testes de carga', 0 from generate_series(1, 500) n
on conflict do nothing;

insert into book (pk, version, isbn, title, description, genre_pk)
select 1000000 + n, 0,
       digits || (10 - (select sum(substr(digits, i, 1)::int * case when i % 2 = 0 then 3 else 1 end) from generate_series(1, 12) i) % 10) % 10,
       'Livro ' || lpad(n::text, 5, '0'), 'Dados dos testes de carga', (select pk from genre order by pk offset n % 5 limit 1)
from (select n, '9791' || lpad(n::text, 8, '0') as digits from generate_series(1, 5000) n) books
on conflict do nothing;

insert into book_authors (book_pk, authors_author_number)
select 1000000 + n, 1000001 + n % 500 from generate_series(1, 5000) n
where not exists (select 1 from book_authors where book_pk = 1000000 + n);
commit;
analyze;

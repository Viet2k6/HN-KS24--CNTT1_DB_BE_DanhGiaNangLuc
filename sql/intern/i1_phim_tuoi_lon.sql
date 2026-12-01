SELECT title, age_rating, duration_min
FROM movies
WHERE age_rating IN ('T16', 'T18')
ORDER BY age_rating DESC, title ASC;

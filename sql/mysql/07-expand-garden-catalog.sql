-- Add two garden studies with different reading goals: history and site analysis.
USE campus_library;
SET NAMES utf8mb4 COLLATE utf8mb4_0900_as_cs;

INSERT INTO book (category_id, title, author, summary, toc_summary, shelf_location, stock_total, stock_available, status)
SELECT c.id, seed.title, seed.author, seed.summary, seed.contents, '待登记', 5, 5, 'ACTIVE'
FROM book_category c
CROSS JOIN (
    SELECT '中国古典园林史' AS title, '周维权' AS author,
           '梳理中国园林的历史演变，比较不同朝代的造园传统及皇家、私家等园林类型。' AS summary,
           '中国园林史；秦汉园林；隋唐园林；宋元园林；明清园林；园名索引' AS contents
    UNION ALL
    SELECT '苏州古典园林', '刘敦桢',
           '以苏州现存名园为实例，结合测绘资料说明中国园林的空间布局、山水处理、建筑和植物配置。',
           '苏州园林实例；园林测绘；空间布局；理水与叠山；园林建筑与花木'
) seed
WHERE c.name = '艺术与建筑'
  AND NOT EXISTS (
      SELECT 1 FROM book b
      WHERE b.title = seed.title AND b.author = seed.author
  );
SELECT ROW_COUNT() AS books_added;

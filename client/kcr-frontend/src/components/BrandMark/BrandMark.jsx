/** Знак бренда: стопка документов (контуры сняты с макета). */
export default function BrandMark({ size = 32 }) {
  return (
    <svg width={size} height={size} viewBox="56 16 32 32" aria-hidden="true" focusable="false">
      <path
        d="M59 27H64V42H76V46H59V27ZM66 18H78L85 25V39H66V18ZM77 21V26H82L77 21Z"
        fill="#C3F36D"
        fillRule="evenodd"
        clipRule="evenodd"
      />
    </svg>
  );
}

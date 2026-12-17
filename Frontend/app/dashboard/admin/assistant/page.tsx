import { redirect } from 'next/navigation';

// L'assistant a désormais une page unique pour tous les profils.
export default function Page() {
  redirect('/dashboard/assistant');
}
